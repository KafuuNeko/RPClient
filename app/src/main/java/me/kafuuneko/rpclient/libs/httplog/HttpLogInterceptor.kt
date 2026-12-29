package me.kafuuneko.rpclient.libs.httplog

import java.io.IOException
import java.util.concurrent.TimeUnit
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.room.entity.HttpLogChunk
import me.kafuuneko.rpclient.libs.room.entity.HttpRequestLog
import me.kafuuneko.rpclient.libs.room.repository.HttpRequestLogRepository
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.ForwardingSink
import okio.ForwardingSource
import okio.buffer

/**
 * 在各客户端原有的连接策略上接入 HTTP 调试日志。
 * - 应用拦截器记录连接前失败，网络拦截器逐跳采集实际头部与未经解压的正文。
 * - 仅旁路复制正在传输的内容，保留一次性请求体和流式响应的读写语义。
 */
class HttpLogInterceptor(private val mLogs: HttpRequestLogRepository) : Interceptor {
    private class CallState {
        val startedAt = System.currentTimeMillis()
        val startNanos = System.nanoTime()
        var reachedNetwork = false
    }

    /**
     * 为一次调用建立计时起点，未进入网络拦截器的 DNS、连接和 TLS 异常也能被记录。
     *
     * @param chain 当前 HTTP 请求的拦截链。
     * @return 保留原有读取方式的响应。
     */
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!AppModel.debugModeEnabled) return chain.proceed(request)
        val state = CallState()
        val tagged = request.newBuilder().tag(CallState::class.java, state).build()
        return try {
            chain.proceed(tagged)
        } catch (error: Exception) {
            if (!state.reachedNetwork) {
                begin(request, state)?.finish(error.toString())
            }
            throw error
        }
    }

    /** 给现有构建器安装成对的拦截器，派生客户端会继承它们。 */
    internal fun install(builder: OkHttpClient.Builder) {
        builder.addInterceptor(this)
        builder.addNetworkInterceptor { chain -> exchange(chain) }
    }

    /** 每跳使用独立记录，重定向后的请求可能具有不同的 URL、方法和认证头。 */
    private fun exchange(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val state = request.tag(CallState::class.java) ?: return chain.proceed(request)
        val timing = if (state.reachedNetwork) CallState() else state
        state.reachedNetwork = true
        val capture = begin(request, timing) ?: return chain.proceed(request)
        // 仅在实际写入时复制，不能为了日志再次执行请求体的 writeTo。
        val body = request.body
        val outbound = if (body == null) request else request.newBuilder()
            .method(request.method, capture.wrap(body))
            .build()
        return try {
            val response = chain.proceed(outbound)
            capture.receive(response) { chain.call().isCanceled() }
        } catch (error: Exception) {
            capture.finish(error.toString())
            throw error
        }
    }

    /** 存储不可用时跳过本次记录，网络请求仍照常执行。 */
    private fun begin(request: Request, state: CallState): Capture? = runCatching {
        val log = HttpRequestLog(
            startedAt = state.startedAt,
            method = request.method,
            url = request.url.toString(),
            requestHeaders = request.headers.rawText(),
        )
        val id = mLogs.start(log) ?: return null
        Capture(log.copy(id = id), state.startNanos)
    }.getOrNull()

    /** OkHttp 的 Headers.toString 会隐藏认证信息，按位置取值同时保留重名字段。 */
    private fun Headers.rawText(): String = buildString {
        for (index in 0 until size) {
            append(name(index)).append(": ").append(value(index)).append("\r\n")
        }
    }

    /**
     * 单次交换的写入状态，不跨调用共享。
     * - 正文按固定块写入，长连接定期发布已收到的片段。
     * - 数据库写入失败或关闭调试后停止采集，不影响上层读取或重试。
     */
    private inner class Capture(
        private var mLog: HttpRequestLog,
        private val mStartNanos: Long,
    ) {
        private val mPending = Buffer()
        private var mPosition = 0
        private var mLastFlush = 0L
        private var mClosed = false

        /**
         * 将原始请求体的写操作转发给网络，保持内容长度和重试约束。
         *
         * @param body 待记录的原始请求体。
         * @return 向网络写入时同步记录内容的请求体。
         */
        fun wrap(body: RequestBody): RequestBody = object : RequestBody() {
            /**
             * 向网络层保留原请求的媒体类型。
             *
             * @return 原请求体声明的类型。
             */
            // 保留原请求的传输属性，记录过程不预读一次性请求体。
            override fun contentType() = body.contentType()

            /**
             * 沿用原请求体的长度声明。
             *
             * @return 已知的字节数或未知长度标记。
             */
            override fun contentLength() = body.contentLength()

            /**
             * 沿用原请求体的重发约束。
             *
             * @return 请求体是否只能发送一次。
             */
            override fun isOneShot() = body.isOneShot()

            /**
             * 保持原请求的双工传输约定。
             *
             * @return 是否采用双工写入。
             */
            override fun isDuplex() = body.isDuplex()

            /**
             * 在真实写出时旁路记录请求字节。
             *
             * @param sink 网络请求的输出通道。
             */
            override fun writeTo(sink: BufferedSink) {
                val copying = object : ForwardingSink(sink) {
                    /**
                     * 在下游消费缓冲区前复制实际写出的区段。
                     *
                     * @param source 原始请求字节所在缓冲区。
                     * @param byteCount 本次写出长度。
                     */
                    override fun write(source: Buffer, byteCount: Long) {
                        copy(source, 0L, byteCount)
                        super.write(source, byteCount)
                    }
                }.buffer()
                body.writeTo(copying)
                copying.emit()
            }
        }

        /**
         * 响应头到达后立即可查，正文交由调用方按原有节奏拉取。
         *
         * @param response 网络层返回的响应。
         * @param cancelled 查询原请求是否已被取消。
         * @return 附带按需记录能力的响应。
         */
        fun receive(response: Response, cancelled: () -> Boolean): Response {
            persist {
                flush()
                mPosition = 0
                mLog = mLog.copy(
                    protocol = response.protocol.toString(),
                    status = response.code,
                    message = response.message,
                    responseHeaders = response.headers.rawText(),
                )
                mLogs.update(mLog)
            }
            // 包装网络层响应源，透明解压、字符集转换和协议解析都在复制之后执行。
            val body = response.body
            if (mClosed || body == null || body.contentLength() == 0L) {
                finish()
                return response
            }
            val stream = body.contentType()?.subtype == "event-stream"
            val source = ResponseSource(body.source(), stream, cancelled)
            return response.newBuilder().body(
                source.buffer().asResponseBody(body.contentType(), body.contentLength())
            ).build()
        }

        /**
         * 正常结束、取消或异常时只收尾一次。
         *
         * @param error 可选的传输失败信息。
         */
        fun finish(error: String? = null) {
            persist {
                flush()
                val duration = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - mStartNanos)
                mLogs.update(mLog.copy(durationMillis = duration, error = error))
            }
            mClosed = true
        }

        /** 分段复制，不把大文件或无限事件流整体驻留在内存中。 */
        private fun copy(source: Buffer, offset: Long, count: Long) = persist {
            var copied = 0L
            while (copied < count) {
                val size = minOf(count - copied, CHUNK_SIZE - mPending.size)
                source.copyTo(mPending, offset + copied, size)
                copied += size
                if (mPending.size == CHUNK_SIZE) flush()
            }
            // 首个响应片段立即可见，不能沿用请求体刚刚写入的时间戳而等待下一帧。
            if (mLog.status != null && (mPosition == 0 || System.nanoTime() - mLastFlush > FLUSH_NANOS)) flush()
        }

        /** 同步追加后再消费下一块，避免慢存储产生无界的待写队列。 */
        private fun flush() {
            if (mPending.exhausted()) return
            mLogs.append(
                HttpLogChunk(
                    logId = mLog.id,
                    response = mLog.status != null,
                    position = mPosition++,
                    bytes = mPending.readByteArray(),
                )
            )
            mLastFlush = System.nanoTime()
        }

        private inline fun persist(write: () -> Unit) {
            if (mClosed) return
            if (!AppModel.debugModeEnabled || runCatching(write).isFailure) {
                mClosed = true
                mPending.clear()
            }
        }

        /** 对调用方实际读取的字节做旁路复制，提前关闭时保留已收到的片段。 */
        private inner class ResponseSource(
            source: BufferedSource,
            private val mStream: Boolean,
            private val mCancelled: () -> Boolean,
        ) : ForwardingSource(source) {
            private var mRead = false

            /**
             * 仅记录调用方实际读取的响应字节。
             *
             * @param sink 接收响应的目标缓冲区。
             * @param byteCount 本次允许读取的最大字节数。
             * @return 实际读取长度，结束时为负一。
             */
            override fun read(sink: Buffer, byteCount: Long): Long {
                val offset = sink.size
                val size = try {
                    super.read(sink, byteCount)
                } catch (error: IOException) {
                    finish(error.toString())
                    throw error
                }
                if (size < 0L) finish(if (mCancelled()) "Canceled" else null) else if (size > 0L) {
                    mRead = true
                    copy(sink, offset, size)
                }
                return size
            }

            /** 关闭响应源并结束尚未收尾的记录。 */
            override fun close() {
                try {
                    // 部分客户端只查状态码。仅对未读的错误响应正文做限时收尾，避免误读成功探测正文。
                    val isUnreadError = !mRead && (mLog.status ?: 0) >= 400
                    if (!mClosed && isUnreadError && !mStream && !mCancelled()) drainUnread()
                    super.close()
                } finally {
                    finish(if (mCancelled()) "Canceled" else null)
                }
            }

            /** 在原有时限内补读被忽略的正文，不能用日志收尾延长网络超时。 */
            private fun drainUnread() {
                val timeout = timeout()
                // 只缩短已有时限，并在退出前恢复。
                val previous = if (timeout.hasDeadline()) timeout.deadlineNanoTime() else null
                val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(100)
                timeout.deadlineNanoTime(minOf(previous ?: deadline, deadline))
                try {
                    val discard = Buffer()
                    while (!mClosed && System.nanoTime() < deadline && read(discard, 8192) >= 0) {
                        discard.clear()
                    }
                    if (!mClosed) finish("Response closed before EOF")
                } catch (_: IOException) {
                    // 业务端已关闭响应，补读失败不能覆盖原请求结果。
                } finally {
                    if (previous == null) timeout.clearDeadline() else timeout.deadlineNanoTime(
                        previous
                    )
                }
            }
        }
    }

    private companion object {
        const val CHUNK_SIZE = 64L * 1024
        const val FLUSH_NANOS = 1_000_000_000L
    }
}
