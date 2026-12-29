package me.kafuuneko.rpclient.libs.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Build
import android.util.LruCache
import coil3.Image
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.DecodeResult
import coil3.decode.DecodeUtils
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.key.Keyer
import coil3.map.Mapper
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.crossfade
import coil3.request.maxBitmapSize
import coil3.size.Size
import coil3.svg.isSvg
import com.caverock.androidsvg.SVG
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.room.model.MessageImagePolicy
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import okhttp3.OkHttpClient
import okio.Buffer
import okio.Path.Companion.toOkioPath

private const val FIREFOX_VERSION = "162.0"
private const val TABLE_IMAGE_MAX_PIXELS = 512

/** 表格按图片自然尺寸布局，单独缓存以免复用正文或预览按容器放大的位图。 */
internal fun ImageRequest.Builder.tableImage(): ImageRequest.Builder =
    size(Size.ORIGINAL)
        .maxBitmapSize(Size(width = TABLE_IMAGE_MAX_PIXELS, height = TABLE_IMAGE_MAX_PIXELS))
        .memoryCacheKeyExtra("markdown", "table")
        .decoderFactory(TableSvgDecoderFactory)

/** SVG 绘制分辨率随屏幕密度变化，行内排版始终使用文档声明的尺寸。 */
private class TableSvgImage(image: Image, val naturalSize: MessageImageSize) : Image by image

/** 位图直接使用解码尺寸，SVG 还原为转换成高分辨率位图之前的尺寸。 */
internal val Image.markdownSize: MessageImageSize
    get() = (this as? TableSvgImage)?.naturalSize ?: MessageImageSize(width, height)

/** 沿用 Coil 的 SVG 识别和 AndroidSVG 解析，分开计算行内尺寸和物理像素。 */
private object TableSvgDecoderFactory : Decoder.Factory {
    /** 只接管表格中的 SVG，其他格式继续使用原有解码器。 */
    override fun create(
        result: SourceFetchResult,
        options: Options,
        imageLoader: ImageLoader
    ): Decoder? {
        if (result.mimeType != "image/svg+xml" && !DecodeUtils.isSvg(result.source.source())) return null
        return Decoder {
            val svg = result.source.source().inputStream().use(SVG::getFromInputStream)
            render(svg = svg, density = options.context.resources.displayMetrics.density)
        }
    }

    private fun render(svg: SVG, density: Float): DecodeResult {
        // 优先保留声明的显示尺寸，仅有 viewBox 的文件按其画布比例排版。
        val viewBox = svg.documentViewBox
        val width = svg.documentWidth.takeIf { it > 0f } ?: viewBox?.width() ?: 300f
        val height = svg.documentHeight.takeIf { it > 0f } ?: viewBox?.height() ?: 150f
        require(width.isFinite() && height.isFinite() && width > 0f && height > 0f) {
            "Invalid SVG dimensions"
        }
        val naturalSize = MessageImageSize(
            width = width.roundToInt().coerceAtLeast(1),
            height = height.roundToInt().coerceAtLeast(1),
        )
        // 只提高栅格化清晰度，限制解码内存，避免高密度屏幕上小图发虚或布局尺寸翻倍。
        val scale = minOf(density, TABLE_IMAGE_MAX_PIXELS / maxOf(width, height))
        val bitmap = Bitmap.createBitmap(
            (width * scale).roundToInt().coerceAtLeast(1),
            (height * scale).roundToInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        if (viewBox == null) svg.setDocumentViewBox(0f, 0f, width, height)
        svg.setDocumentWidth("100%")
        svg.setDocumentHeight("100%")
        svg.renderToCanvas(Canvas(bitmap))
        return DecodeResult(image = TableSvgImage(bitmap.asImage(), naturalSize), isSampled = true)
    }
}

/**
 * 专用于在线图片加载与导出的 OkHttp 客户端包装，避免污染 LLM 调试日志或携带业务凭据。
 *
 * @property client 已配置独立超时与重定向策略的 OkHttpClient 实例。
 */
class MarkdownImageHttpClient(val client: OkHttpClient)

/**
 * 已在单条消息附件范围内匹配成功的本地图片加载请求。
 *
 * - 只能由消息渲染层先用当前消息的 `sha256 -> uuid` 映射校验后构造，确保无法跨消息或跨会话读取私有文件。
 *
 * @property uuid 属于当前消息的附件文件索引 UUID。
 * @property sha256 对应的 64 位小写内容摘要，用于稳定的内存缓存键。
 */
data class ScopedLocalImageRequest(
    val uuid: String,
    val sha256: String,
)

/**
 * 轻量化内存尺寸缓存，用于记录已加载 Markdown 图片的自然尺寸，防止列表复用时产生高度跳动。
 */
internal object MarkdownImageSizeCache {
    private val mCache = LruCache<String, MessageImageSize>(MAX_ENTRIES)

    /**
     * 读取指定目标键对应的已知自然尺寸。
     *
     * @param key 图片目标的缓存键。
     * @return 已知像素尺寸，未命中时为空。
     */
    fun get(key: String): MessageImageSize? = mCache.get(key)

    /**
     * 写入或更新已加载图片的自然像素尺寸。
     *
     * @param key 图片目标的缓存键。
     * @param size 加载后得到的自然像素尺寸。
     */
    fun put(key: String, size: MessageImageSize) {
        if (size.width <= 0 || size.height <= 0) return
        mCache.put(key, size)
    }

    private const val MAX_ENTRIES = 256
}

/**
 * 创建与 LLM 业务请求隔离的图片专用 OkHttpClient。
 *
 * - 不安装 LLM 原始 HTTP 调试日志拦截器，避免图片二进制流刷屏日志库；
 * - 使用 Firefox Android 的标识，兼容拒绝通用 HTTP 库默认标识的图片站点。
 * - 设置合理的连接与读取超时并允许常规重定向。
 */
internal fun createMarkdownImageHttpClient(): MarkdownImageHttpClient {
    // 仅为 Markdown 图片请求设置移动浏览器标识，兼容按客户端类型返回资源的图床。
    val userAgent = "Mozilla/5.0 (Android ${Build.VERSION.RELEASE}; Mobile; rv:$FIREFOX_VERSION) " +
        "Gecko/$FIREFOX_VERSION Firefox/$FIREFOX_VERSION"
    // 图片响应含二进制数据，使用独立客户端以隔离模型请求日志与拦截器。
    val client = OkHttpClient.Builder()
        .connectTimeout(timeout = 15, unit = TimeUnit.SECONDS)
        .readTimeout(timeout = 20, unit = TimeUnit.SECONDS)
        .writeTimeout(timeout = 15, unit = TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", userAgent)
                .build()
            chain.proceed(request)
        }
        .build()
    return MarkdownImageHttpClient(client)
}

/**
 * 构建应用级 Coil 3 [ImageLoader]，统一承接在线 Markdown 图片与单条消息内的本地附件图片加载。
 *
 * 核心能力：
 * - 网络通道使用独立 [MarkdownImageHttpClient] 自动加载 HTTP/HTTPS 在线图片；
 * - 自定义 [ScopedLocalImageFetcher] 复用 [FileRepository.withFileLease] 按当前消息附件 UUID 读取本地图片；
 * - 集成 GIF / 动画 WebP 解码器，并在缓存目录下维护独立磁盘与内存 LRU 缓存。
 *
 * @param context Coil 平台上下文。
 * @param httpClient 图片专用网络客户端包装。
 * @param fileRepositoryProvider 延迟获取文件仓库的回调，兼容非主进程无 Koin 环境。
 * @return 配置完成的应用级 [ImageLoader]。
 */
internal fun createAppImageLoader(
    context: PlatformContext,
    httpClient: MarkdownImageHttpClient,
    fileRepositoryProvider: () -> FileRepository?,
): ImageLoader {
    val androidContext = context as Context
    return ImageLoader.Builder(context)
        .components {
            // 在线图片交由专用 OkHttp 客户端拉取。
            add(OkHttpNetworkFetcherFactory(callFactory = { httpClient.client }))
            // 支持将受控的远程目标模型直接映射为 URL 字符串交给网络 Fetcher。
            add(RemoteUrlImageMapper())
            // 支持按已校验归属当前消息的附件 UUID 从文件仓库读取本地图片。
            add(ScopedLocalImageKeyer())
            add(ScopedLocalImageFetcher.Factory(fileRepositoryProvider))
            // 启用 GIF 及动画 WebP 解码，API 28+ 优先使用系统硬件加速解码器。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                add(AnimatedImageDecoder.Factory())
            } else {
                add(GifDecoder.Factory())
            }
        }
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(context = context, percent = 0.20)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(File(androidContext.cacheDir, "markdown_image_cache").toOkioPath())
                .maxSizeBytes(64L * 1024 * 1024)
                .build()
        }
        .crossfade(true)
        .build()
}

/** 将 [MarkdownImageTarget.RemoteUrl] 映射为标准 URL 字符串供 Coil 网络层处理与缓存。 */
private class RemoteUrlImageMapper : Mapper<MarkdownImageTarget.RemoteUrl, String> {
    /**
     * 将已解析的远程图片目标交给网络加载器。
     *
     * @param data 远程图片目标。
     * @param options 当前图片请求选项。
     * @return 加载器可识别的远程地址。
     */
    override fun map(data: MarkdownImageTarget.RemoteUrl, options: Options): String = data.url
}

/** 为单条消息内的本地图片请求生成稳定的内存缓存键。 */
private class ScopedLocalImageKeyer : Keyer<ScopedLocalImageRequest> {
    /**
     * 按本地图片的访问范围区分缓存。
     *
     * @param data 带作用域的本地图片请求。
     * @param options 当前图片请求选项。
     * @return 用于图片加载的缓存键。
     */
    override fun key(data: ScopedLocalImageRequest, options: Options): String =
        "rpclient_message_image:${data.uuid}:${data.sha256}"
}

/**
 * 复用 [FileRepository.withFileLease] 按附件 UUID 安全读取单条消息内本地图片的自定义 Coil Fetcher。
 *
 * - 校验文件头为真实图像后将有界字节复制到缓冲并立即释放租约，绝不暴露私有路径；
 * - 附件缺失或非图片文件时抛出 [IOException] 交由 UI 呈现缺失占位。
 */
private class ScopedLocalImageFetcher(
    private val mRequest: ScopedLocalImageRequest,
    private val mOptions: Options,
    private val mFileRepositoryProvider: () -> FileRepository?,
) : Fetcher {
    /**
     * 在允许的访问范围内读取并校验本地图片。
     *
     * @return 可交给图片解码器的资源。
     */
    override suspend fun fetch(): FetchResult {
        val repository = mFileRepositoryProvider()
            ?: throw IOException("Local file repository is unavailable")
        val payload = try {
            repository.withFileLease(mRequest.uuid) { file ->
                readValidatedImageBytes(file)
            }
        } catch (_: ImageRequestException) {
            null
        } ?: throw IOException("Message image not found or invalid")
        return SourceFetchResult(
            source = ImageSource(source = payload.buffer, fileSystem = mOptions.fileSystem),
            mimeType = payload.mimeType,
            dataSource = DataSource.DISK,
        )
    }

    /** 校验物理文件大小与真实图像头后按块复制至 Okio Buffer。 */
    private suspend fun readValidatedImageBytes(file: File): ValidatedLocalImage? {
        // 在读取像素前检查文件长度与图像头，避免为无效资源分配大块内存。
        val length = file.length()
        if (length <= 0L || length > MessageImagePolicy.MAX_ORIGINAL_BYTES) return null
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            BitmapFactory.decodeFile(file.absolutePath, this)
        }
        val mimeType = bounds.outMimeType
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || mimeType.isNullOrBlank()) {
            return null
        }
        if (bounds.outWidth.toLong() * bounds.outHeight > MessageImagePolicy.MAX_ORIGINAL_PIXELS) {
            return null
        }
        val buffer = Buffer()
        file.inputStream().use { input ->
            val chunk = ByteArray(8192)
            var copied = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(chunk)
                if (read < 0) break
                copied += read
                if (copied > MessageImagePolicy.MAX_ORIGINAL_BYTES) return null
                buffer.write(chunk, 0, read)
            }
        }
        return ValidatedLocalImage(buffer = buffer, mimeType = mimeType)
    }

    private data class ValidatedLocalImage(
        val buffer: Buffer,
        val mimeType: String,
    )

    class Factory(
        private val mFileRepositoryProvider: () -> FileRepository?,
    ) : Fetcher.Factory<ScopedLocalImageRequest> {
        /**
         * 为当前作用域创建本地图片读取器。
         *
         * @param data 已确定访问范围的图片请求。
         * @param options 本次加载选项。
         * @param imageLoader 发起请求的图片加载器。
         * @return 绑定本地资源的读取器。
         */
        override fun create(
            data: ScopedLocalImageRequest,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher = ScopedLocalImageFetcher(
            mRequest = data,
            mOptions = options,
            mFileRepositoryProvider = mFileRepositoryProvider,
        )
    }
}
