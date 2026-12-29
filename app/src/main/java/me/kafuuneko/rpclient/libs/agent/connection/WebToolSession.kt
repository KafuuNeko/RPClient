package me.kafuuneko.rpclient.libs.agent.connection

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec

/**
 * 一次连续运行的网页缓存和模型计量器。
 * - 仅缓存无认证、成功的网页正文，按工具配置和动态地址权限隔离。
 * - 停止、等待或完成后随协程释放，不写入检查点。
 */
internal class WebToolSession(
    val hostedNames: Set<String> = emptySet(),
    private val mCount: (String) -> Int = { it.length },
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<WebToolSession> {
        const val PAGE_TOKENS = 512
    }

    private val mPages = linkedMapOf<Triple<String, String, Boolean>, ToolHttpPayload>()
    private val mCooling = mutableSetOf<String>()

    /**
     * 若已在本轮触发限流，后续自动搜索优先使用其他来源。
     *
     * @param id 搜索来源标识。
     * @return 本轮是否应暂时避开该来源。
     */
    fun isCooling(id: String): Boolean = id in mCooling

    /**
     * 仅在本轮记录来源标识，不缓存查询内容。
     *
     * @param id 触发限流的搜索来源标识。
     */
    fun cool(id: String) {
        mCooling.add(id)
    }

    /** 等待真实时间流逝后清空页缓存，确保后续重读网页获取最新状态。 */
    fun clearPages() {
        mPages.clear()
    }

    /**
     * 按原始地址重用分页快照，已授权的调用方才能访问。
     *
     * @param toolKey 隔离不同工具响应的标识。
     * @param url 调用方请求的原始地址。
     * @param allowPrivateNetworkAccess 当前调用的局域网授权。
     * @param load 缓存未命中时的获取操作。
     * @return 与地址和授权范围匹配的响应快照。
     */
    suspend fun read(
        toolKey: String,
        url: String,
        allowPrivateNetworkAccess: Boolean = false,
        load: suspend () -> ToolHttpPayload
    ): ToolHttpPayload {
        val key = Triple(toolKey, url, allowPrivateNetworkAccess)
        mPages[key]?.let { return it }
        val payload = load()
        if (!payload.metadataOnly && payload.status in 200..299) {
            // 串行 HTTP 调用共享小型缓存，目录和页面内容均设上限。
            while (mPages.size >= 4 || mPages.values.sumOf { it.text.length } + payload.text.length > 2_097_152) {
                val oldest = mPages.keys.firstOrNull() ?: return payload
                mPages.remove(oldest)
            }
            mPages[key] = payload
        }
        return payload
    }

    /** 用当前模型计算整个工具结果的开销，也保留全局字符与字节边界。 */
    private fun fits(result: ToolResult.Success): Boolean {
        val raw = try {
            ToolResultCodec.encode(result).toString()
        } catch (_: IllegalArgumentException) {
            return false
        }
        return mCount(raw) <= PAGE_TOKENS
    }

    /**
     * 在完整条目之间分页，长地址不切成不可用的片段。
     *
     * @param metadata 当前页沿用的响应元数据。
     * @param rows 按原始顺序产生的候选记录。
     * @param offset 当前页起始位置。
     * @param limit 最多保留的记录数。
     * @param more 上游是否仍有后续记录。
     * @param canPage 是否允许模型继续翻页。
     * @param nextOffset 由实际返回条数计算下一页起点。
     * @return 保留完整记录并标记截断情况的结果。
     */
    fun rows(
        metadata: JsonObject,
        rows: Sequence<JsonElement>,
        offset: Int,
        limit: Int = 12,
        more: Boolean = false,
        canPage: Boolean = true,
        nextOffset: (Int) -> Int = { offset + it },
    ): ToolResult {
        val items = JsonArray()
        val data = metadata.deepCopy().apply { add("items", items) }
        fun result(truncated: Boolean): ToolResult.Success {
            val next = nextOffset(items.size())
            if (truncated && canPage) data.addProperty("nextPageOffset", next)
            else data.remove("nextPageOffset")
            return ToolResult.Success(data = data, truncated = truncated)
        }
        // 多看一项来判断还有没有下一页，避免遍历整个文档。
        val iterator = rows.iterator()
        while (iterator.hasNext() && items.size() < limit) {
            items.add(iterator.next())
            if (!fits(result(more || iterator.hasNext()))) {
                items.remove(items.size() - 1)
                if (items.isEmpty) return ToolResult.RecoverableError(ToolErrorCode.HTTP_ITEM_TOO_LARGE)
                return result(truncated = true)
            }
        }
        val page = result(more || iterator.hasNext())
        return if (fits(page)) page else ToolResult.RecoverableError(ToolErrorCode.HTTP_ITEM_TOO_LARGE)
    }

    /**
     * 用真实结果信封复核正文页长，偏移始终指向尚未返回的首字符。
     *
     * @param metadata 当前页的响应元数据。
     * @param text 待分页的可见正文。
     * @param offset 本页起始字符位置。
     * @return 符合工具结果预算的正文片段与续读位置。
     */
    fun text(metadata: JsonObject, text: String, offset: Int): ToolResult {
        if (offset !in 0..text.length || text.getOrNull(offset)?.isLowSurrogate() == true) {
            return ToolResult.RecoverableError(ToolErrorCode.HTTP_INVALID_CURSOR)
        }
        fun page(end: Int): ToolResult.Success {
            val data = metadata.deepCopy()
            data.addProperty("text", text.substring(offset, end))
            if (end < text.length) data.addProperty("nextPageOffset", end)
            return ToolResult.Success(
                data = data,
                textOffset = offset,
                truncated = end < text.length
            )
        }
        // 优先尝试短页，超额时逐步缩小，避免对长文全文分词。
        var end = minOf(offset + 2048, text.length)
        do {
            if (text.getOrNull(end)?.isLowSurrogate() == true) end--
            if (end <= offset && offset < text.length) break
            val result = page(end)
            if (fits(result)) return result
            end = offset + (end - offset) * 3 / 4
        } while (end > offset)
        return ToolResult.RecoverableError(ToolErrorCode.HTTP_ITEM_TOO_LARGE)
    }

    /**
     * 仅检查响应元数据时保留状态和类型，异常长的最终地址整体省略。
     *
     * @param data 要返回的资源元数据。
     * @return 不附带正文的工具结果。
     */
    fun metadata(data: JsonObject): ToolResult {
        val result = ToolResult.Success(data)
        if (fits(result)) return result
        data.remove("finalUrl")
        data.remove("title")
        return ToolResult.Success(data = data, truncated = true)
    }
}
