package me.kafuuneko.rpclient.ui.message

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.MarkdownMessageText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 在真实 Compose 测量和绘制中验证表格的内存、行高和布局方向边界。 */
class MarkdownTableTest {
    @get:Rule
    val compose = createComposeRule()

    /** 宽表头下的大量短行不能创建数万个空文本节点，末行仍可滚动到达。 */
    @Test
    fun sparseRowsRenderOnlyTheirContent() {
        val source = "|a".repeat(64) + "|\n" + "|-".repeat(64) + "|\n" +
            "|x|\n".repeat(511) + "|![末行](https://example.org/image)|"
        showMessage(source)
        val chunks = renderedTexts()
        assertTrue(chunks.size < 512)
        assertEquals(511, chunks.sumOf { part -> part.text.count { it == 'x' } })
        compose.onNodeWithText("末行", substring = true).performScrollTo().assertIsDisplayed()
    }

    /** 旧布局会将整行高度传给固定约束而抛异常，切分后长链接和末尾文字都应保留。 */
    @Test
    fun oversizedCellKeepsUnicodeLinksAndLastCharacter() {
        val label = "😀".repeat(1_100)
        val content = "甲".repeat(70_000) + "终"
        showMessage("|属性|说明|\n|---|---|\n|[Ｘ$label](https://example.org/)|$content|")

        // 拼接可见文本核对完整性，额外检查单个文本节点没有截断代理对或丢失链接。
        val chunks = renderedTexts()
        assertEquals("属性 | 说明\nＸ$label | $content", chunks.joinToString("") { it.text })
        assertTrue(chunks.none { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
        val linkedText = chunks.joinToString("") { part ->
            part.getLinkAnnotations(start = 0, end = part.length).joinToString("") {
                part.text.substring(it.start, it.end)
            }
        }
        assertEquals("Ｘ$label", linkedText)
        compose.onNodeWithText("终", substring = true).performScrollTo().assertIsDisplayed()
    }

    /** 镜像后列间的竖线仍应出现在两列之间，短行缺失的尾列也应补齐。 */
    @Test
    fun columnDividerFollowsLayoutDirection() {
        val direction = mutableStateOf(LayoutDirection.Ltr)
        compose.setContent {
            AppTheme(darkTheme = false, dynamicColor = false) {
                // 两列均为最小宽度，固定密度后内线应在容器中点。
                CompositionLocalProvider(
                    LocalLayoutDirection provides direction.value,
                    LocalDensity provides Density(density = 2f, fontScale = 1f),
                ) {
                    Box(
                        modifier = Modifier
                            .width(96.dp)
                            .background(Color.White)
                            .testTag("grid"),
                    ) {
                        MarkdownMessageText(content = "|a|b|\n|-|-|\n|x|", isUser = false)
                    }
                }
            }
        }

        // 在数据行中部取样，避开表头、文字和水平边框。
        for (value in LayoutDirection.entries) {
            compose.runOnIdle { direction.value = value }
            val pixels = compose.onNodeWithTag("grid").captureToImage().toPixelMap()
            val center = pixels.width / 2
            val y = pixels.height * 3 / 4
            val line = (center - 1..center).minOf { pixels[it, y].luminance() }
            assertTrue(
                "Missing column divider in $value",
                line < pixels[center + 4, y].luminance() - 0.05f
            )
        }
    }

    private fun showMessage(source: String) {
        compose.setContent {
            AppTheme(dynamicColor = false) {
                Box(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    MarkdownMessageText(content = source, isUser = false)
                }
            }
        }
    }

    private fun renderedTexts(): List<AnnotatedString> = compose.onAllNodes(
        matcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),
        useUnmergedTree = true,
    ).fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.Text] }
}
