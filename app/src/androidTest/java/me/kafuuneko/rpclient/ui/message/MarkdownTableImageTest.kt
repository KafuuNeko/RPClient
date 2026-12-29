package me.kafuuneko.rpclient.ui.message

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.MarkdownMessageText
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

/** 真实加载表格中的本地附件与回环服务图片，验证固有尺寸测量和触摸预览。 */
class MarkdownTableImageTest {
    @get:Rule
    val compose = createComposeRule()

    /** 仅当前消息授权的附件能加载，移除授权后旧缩略图也必须消失。 */
    @Test
    fun localImageUsesMessageScope() {
        val files = GlobalContext.get().get<FileRepository>()
        val uuid = runBlocking { files.saveFile(bytes = png(), mimeType = "image/png") }
        try {
            val hash = runBlocking { requireNotNull(files.getFileEntity(uuid)).hash }
            val loaded = AtomicReference<String>()
            val clicked = AtomicReference<String>()
            val scope = mutableStateOf(mapOf(hash to uuid))
            val destination = "rpclient://image/$hash"
            // 同一个地址在消息授权范围变化后不能继续复用之前的可点击图片。
            compose.setContent {
                AppTheme(dynamicColor = false) {
                    MarkdownMessageText(
                        content = "|名称|图片|\n|---|---|\n|附件|**![立绘]($destination)**|",
                        isUser = false,
                        localImageUuidsByHash = scope.value,
                        onImageMeasured = { uri, _ -> loaded.set(uri) },
                        onLocalImageClick = { clicked.set(it) },
                    )
                }
            }
            compose.waitUntil(8_000) { loaded.get() == destination }
            val image = compose.onNodeWithContentDescription("立绘", useUnmergedTree = true)
            image.assertIsDisplayed().performTouchInput { click(center) }
            compose.runOnIdle { assertEquals(uuid, clicked.get()) }
            compose.runOnIdle { scope.value = emptyMap() }
            image.assertDoesNotExist()
        } finally {
            runBlocking { files.deleteFile(uuid) }
        }
    }

    /** 从回环服务加载标准图片语法，图文混排可点击，原始 HTML 保持文本。 */
    @Test
    fun webImageOpensPreviewAndPreservesSurroundingText() {
        assertTableImage(
            path = "image.png",
            contentType = "image/png",
            bytes = png(),
            expectedSize = DpSize(96.dp, 48.dp),
        )
    }

    /** 徽章服务的地址没有文件扩展名，带字符集的 SVG 响应也要能解码并打开预览。 */
    @Test
    fun extensionlessSvgBadgeOpensPreview() {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="146" height="20">
                <rect width="146" height="20" rx="3" fill="#007ec6"/>
                <text x="8" y="14" font-size="11" fill="white">Table Image</text>
            </svg>
        """.trimIndent()
        assertTableImage(
            path = "badge/Markdown-Table_Image-blue",
            contentType = "image/svg+xml;charset=utf-8",
            bytes = svg.toByteArray(),
            expectedSize = DpSize(146.dp, 20.dp),
        )
    }

    /** SVG 画布坐标可以大于声明的宽高，小图标仍应使用声明尺寸。 */
    @Test
    fun smallSvgIconPreservesDeclaredSize() {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" width="16" height="16" viewBox="0 0 64 64">
                <circle cx="32" cy="32" r="32" fill="#007ec6"/>
            </svg>
        """.trimIndent()
        assertTableImage(
            path = "icon.svg",
            contentType = "image/svg+xml",
            bytes = svg.toByteArray(),
            expectedSize = DpSize(16.dp, 16.dp),
        )
    }

    /** 未声明尺寸的 SVG 从 viewBox 取得比例，不能套用方形占位。 */
    @Test
    fun svgWithOnlyViewBoxPreservesAspectRatio() {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 80 32">
                <rect width="80" height="32" fill="#007ec6"/>
            </svg>
        """.trimIndent()
        assertTableImage(
            path = "inline",
            contentType = "image/svg+xml",
            bytes = svg.toByteArray(),
            expectedSize = DpSize(80.dp, 32.dp),
        )
    }

    private fun assertTableImage(
        path: String,
        contentType: String,
        bytes: ByteArray,
        expectedSize: DpSize,
    ) {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val url = "http://127.0.0.1:${server.localPort}/$path"
            val loaded = AtomicReference<String>()
            val clicked = AtomicReference<Pair<String, String>>()
            serveImage(server, contentType, bytes)
            // 覆盖同一单元格中的前后文字和邻行的普通 HTML 字面量。
            compose.setContent {
                AppTheme(dynamicColor = false) {
                    Box(modifier = Modifier.padding(12.dp)) {
                        MarkdownMessageText(
                            content = "|写法|渲染效果|\n|---|---|\n|图片|前![徽章]($url)后|\n|HTML|<img src=\"$url\">|",
                            isUser = false,
                            onImageMeasured = { uri, _ -> loaded.set(uri) },
                            onRemoteImageClick = { target, alt -> clicked.set(target.url to alt) },
                        )
                    }
                }
            }
            compose.waitUntil(8_000) { loaded.get() == url }
            compose.onNodeWithText("前徽章后", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("<img src=\"$url\">", useUnmergedTree = true).assertIsDisplayed()
            // 实测行内节点边界，避免图片虽然等比绘制，外层仍保留整块固定尺寸。
            val image = compose.onNodeWithContentDescription("徽章", useUnmergedTree = true)
            val bounds = image.getUnclippedBoundsInRoot()
            assertEquals(expectedSize.width.value, bounds.width.value, 1f)
            assertEquals(expectedSize.height.value, bounds.height.value, 1f)
            // 所有测试图片的中心均为蓝色，解码成功但绘制为空时不能通过。
            compose.waitUntil(3_000) {
                val pixels = image.captureToImage().toPixelMap()
                val center = pixels[pixels.width / 2, pixels.height / 2]
                center.blue - center.red > 0.4f
            }
            image.assertIsDisplayed().performTouchInput { click(center) }
            compose.runOnIdle { assertEquals(url to "徽章", clicked.get()) }
        }
    }

    private fun png(): ByteArray {
        val bitmap = Bitmap.createBitmap(96, 48, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xff1279da.toInt())
        return ByteArrayOutputStream().use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            bitmap.recycle()
            stream.toByteArray()
        }
    }

    private fun serveImage(server: ServerSocket, contentType: String, bytes: ByteArray) {
        thread(isDaemon = true) {
            server.accept().use { socket ->
                socket.soTimeout = 5_000
                val reader = socket.getInputStream().bufferedReader()
                // 等待请求头结束，使用单次连接返回测试图片，无需访问外网。
                while (!reader.readLine().isNullOrEmpty()) Unit
                val headers = "HTTP/1.1 200 OK\r\nContent-Type: $contentType\r\n" +
                    "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                val output = socket.getOutputStream()
                output.write(headers.toByteArray())
                output.write(bytes)
                output.flush()
            }
        }
    }
}
