package me.kafuuneko.rpclient.ui.message

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.contextmenu.data.ProcessTextKey
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.media.MessageImageState
import me.kafuuneko.rpclient.model.MessageContentPart
import me.kafuuneko.rpclient.testing.clickSelectionMenuItem
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.MarkdownMessageText
import me.kafuuneko.rpclient.ui.widgets.MarkdownUriHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** 验证真实选择菜单与 Android 文本处理、分享协议之间的衔接。 */
class MessageTextSelectionTest {
    @get:Rule
    val compose = createComposeRule()

    /** 超长气泡滚动到底部后，真实触摸应交给链接，不能被外层气泡截获。 */
    @Test
    fun tapLinkAtBottomOfTallBubble() {
        val opened = mutableListOf<String>()
        val url = "https://example.org/page_(section)?q=1#tag"
        val content = "- [Read **more**]($url)"
        compose.setContent {
            AppTheme(dynamicColor = false) {
                CompositionLocalProvider(LocalUriHandler provides MarkdownUriHandler { opened.add(it) }) {
                    Box(Modifier.verticalScroll(rememberScrollState())) {
                        ConversationMessageBubble(
                            message = ConversationMessageItem(
                                id = "link",
                                role = ConversationMessageRole.Assistant,
                                speaker = "Speaker",
                                content = content,
                                parts = listOf(MessageContentPart.Text(content)),
                                time = "",
                            ),
                            imageState = MessageImageState(),
                            expandedThinkBlockIds = emptySet(),
                            editing = false,
                            editingDraft = "",
                            onToggleThinkBlock = {},
                            onCopyCodeBlock = {},
                            onEditingDraftChange = {},
                            onSaveEdit = {},
                            onCancelEdit = {},
                            onImageAction = {},
                            actions = {},
                            // 用固定像素高度模拟多张图片占用的空间，避免依赖网络和设备密度。
                            agentContent = {
                                Spacer(Modifier.height(with(LocalDensity.current) { 12_000.toDp() }))
                            },
                        )
                    }
                }
            }
        }
        // 使用实际字形坐标点击，语义点击会绕过图层的触摸命中检查。
        val text = compose.onNodeWithText("Read more", useUnmergedTree = true)
        text.performScrollTo()
        val layouts = mutableListOf<TextLayoutResult>()
        text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        text.performTouchInput { click(layouts.single().getBoundingBox(offset = 6).center) }
        compose.runOnIdle { assertEquals(listOf(url), opened) }
    }

    /** 分享选中的 Markdown 渲染片段，且不通过剪贴板中转。 */
    @Test
    fun shareOnlySelectedTextWithoutChangingClipboard() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val outgoing = LinkedBlockingQueue<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_CHOOSER) return null
                outgoing.offer(intent)
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            // 系统智能选区可能也提供同名分享项，此用例只保留真实的文本处理入口。
            selectRenderedWord(
                selectionModifier = Modifier.filterTextContextMenuComponents { component ->
                    component.key is ProcessTextKey
                },
            )
            val clipboard = compose.runOnIdle {
                context.getSystemService(ClipboardManager::class.java)
            }
            val originalClipboard = compose.runOnIdle { clipboard.primaryClip }
            // 从系统浮动菜单进入，覆盖 Compose 截取文本和内部 Activity 的完整调用路径。
            compose.clickSelectionMenuItem(context.getString(R.string.text_selection_share))
            val chooser = outgoing.poll(5, TimeUnit.SECONDS)
            assertNotNull("The selection menu should open the Android sharesheet", chooser)
            @Suppress("DEPRECATION")
            val sendIntent = chooser!!.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
            assertEquals(Intent.ACTION_SEND, sendIntent.action)
            assertEquals("text/plain", sendIntent.type)
            assertEquals("selected", sendIntent.getStringExtra(Intent.EXTRA_TEXT))
            compose.waitForIdle()
            compose.runOnIdle {
                val currentClipboard = clipboard.primaryClip
                assertEquals(
                    originalClipboard?.description?.timestamp,
                    currentClipboard?.description?.timestamp
                )
                assertEquals(
                    originalClipboard?.getItemAt(0)?.text?.toString(),
                    currentClipboard?.getItemAt(0)?.text?.toString(),
                )
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    /** 第三方文本处理入口可被菜单发现，并收到实际选中的片段。 */
    @Test
    fun externalTextProcessorReceivesSelectedText() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val processorPackage = instrumentation.context.packageName
        val outgoing = LinkedBlockingQueue<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.component?.packageName != processorPackage) return null
                outgoing.offer(intent)
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            // 测试清单用 APK 包名作为菜单标签，区分设备上并存的文本处理入口。
            selectRenderedWord()
            compose.clickSelectionMenuItem(processorPackage)
            val request = outgoing.poll(5, TimeUnit.SECONDS)
            assertNotNull("The menu should discover external text processors", request)
            assertEquals(Intent.ACTION_PROCESS_TEXT, request!!.action)
            assertEquals(
                "selected",
                request.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT).toString()
            )
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    /**
     * 在聊天正文中长按同一个渲染词。
     * @param selectionModifier 用于限定当前用例可点击的选择菜单项。
     */
    private fun selectRenderedWord(selectionModifier: Modifier = Modifier) {
        compose.setContent {
            AppTheme {
                Box(Modifier.padding(48.dp)) {
                    MarkdownMessageText(
                        content = "Before **selected** after.\n\nOther paragraph.",
                        isUser = false,
                        modifier = selectionModifier,
                    )
                }
            }
        }
        // 依据排版结果长按目标单词，避免依赖设备分辨率或固定屏幕坐标。
        val layouts = mutableListOf<TextLayoutResult>()
        val text = compose.onNodeWithText("Before selected after.")
        text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        text.performTouchInput { longClick(layouts.single().getBoundingBox(offset = 9).center) }
        compose.waitForIdle()
    }
}
