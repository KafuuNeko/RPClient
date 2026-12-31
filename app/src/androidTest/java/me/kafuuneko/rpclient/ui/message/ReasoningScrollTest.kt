package me.kafuuneko.rpclient.ui.message

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.media.MessageImageState
import me.kafuuneko.rpclient.model.MessageHistoryLoadState
import me.kafuuneko.rpclient.model.toMessageContentParts
import me.kafuuneko.rpclient.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 验证思考块展开时的列表定位与流式追加期间的手动回看。 */
class ReasoningScrollTest {
    @get:Rule
    val mCompose = createComposeRule()
    private val mLines = (1..35).joinToString("\n") { "Line $it" }

    /** 正文尚未开始输出时，展开动画结束后就应能看到尾消息底部。 */
    @Test
    fun expandingStreamingThoughtKeepsTailAtBottom() {
        val expanded = mutableStateOf(emptySet<String>())
        val text = mutableStateOf("<think>$mLines")
        mCompose.setContent {
            AppTheme {
                val message = ConversationMessageItem(
                    id = "tail",
                    role = ConversationMessageRole.Assistant,
                    speaker = "Alex",
                    content = text.value,
                    parts = text.value.toMessageContentParts("tail"),
                    time = "14:00",
                    isStreaming = true,
                )
                // 足够高的页头让折叠和展开时的列表都能滚动。
                ConversationMessageList(
                    messages = listOf(message),
                    itemId = { it.id },
                    itemContentType = { it.role },
                    itemContentKey = { messageScrollFollowKey(it.parts, expanded.value) },
                    canLoadOlderMessages = false,
                    historyLoadState = MessageHistoryLoadState.None,
                    searchAnchorMessageId = null,
                    canLoadNewerMessages = false,
                    expandedThinkBlockIds = expanded.value,
                    onLoadOlderMessages = {},
                    onLoadNewerMessages = {},
                    onReturnToLatest = {},
                    onReachLatestMessage = {},
                    modifier = Modifier.height(360.dp),
                    startHeader = { Spacer(Modifier.height(600.dp)) },
                ) { _, item ->
                    ConversationMessageBubble(
                        message = item,
                        imageState = MessageImageState(),
                        expandedThinkBlockIds = expanded.value,
                        editing = false,
                        editingDraft = "",
                        onToggleThinkBlock = { expanded.value = setOf(it) },
                        onCopyCodeBlock = {},
                        onEditingDraftChange = {},
                        onSaveEdit = {},
                        onCancelEdit = {},
                        onImageAction = {},
                        actions = {},
                        modifier = Modifier.testTag("tail"),
                    )
                }
            }
        }

        // 用未裁剪的边界确认整个气泡都在列表内，避免只看到标题也通过测试。
        val bubble = mCompose.onNodeWithTag("tail", useUnmergedTree = true)
        val bottom = bubble.getUnclippedBoundsInRoot().bottom
        val show =
            InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.show)
        mCompose.onNodeWithContentDescription(show, useUnmergedTree = true).performClick()
        mCompose.onNodeWithText(mLines, useUnmergedTree = true).assertIsDisplayed()
        assertEquals(bottom, bubble.getUnclippedBoundsInRoot().bottom)
        mCompose.runOnIdle { text.value += "\nMore" }
        assertEquals(bottom, bubble.getUnclippedBoundsInRoot().bottom)
    }

    /** 滑块离开底部后追加一行应保持阅读位置，拖回底部后再追加应继续跟随。 */
    @Test
    fun draggingThumbPausesAndResumesStreamingFollow() {
        val text = mutableStateOf(mLines)
        mCompose.setContent {
            AppTheme {
                ReasoningScrollViewport(
                    viewportKey = "stream",
                    reasoning = text.value,
                    streaming = true,
                    streamingHeight = 160.dp,
                    completedMaxHeight = 240.dp,
                    modifier = Modifier.testTag("viewport"),
                )
            }
        }
        val viewport = mCompose.onNodeWithTag("viewport")
        fun range() =
            viewport.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]

        // 通过内容手势唤出滑块，在底端抓住它并上拖。
        viewport.performTouchInput { swipeDown() }
        viewport.performTouchInput { swipeUp() }
        assertEquals(range().maxValue(), range().value())
        viewport.performTouchInput {
            val x = right - 6.dp.toPx()
            swipe(Offset(x, bottom - 22.dp.toPx()), Offset(x, centerY))
        }
        val position = range().value()
        assertTrue(position > 0 && position < range().maxValue())
        mCompose.runOnIdle { text.value += "\nMore" }
        assertEquals(position, range().value())

        // 再次拖到末端，确认恢复跟随使用的是松手后的最终位置。
        viewport.performTouchInput {
            val x = right - 6.dp.toPx()
            swipe(Offset(x, centerY), Offset(x, bottom))
        }
        assertEquals(range().maxValue(), range().value())
        mCompose.runOnIdle { text.value += "\nNext" }
        assertEquals(range().maxValue(), range().value())
    }
}
