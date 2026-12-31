package me.kafuuneko.rpclient.feature.storyeditor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryDraft
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryDraftSnapshot
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryEditedTextRange
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryEditorDocument
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryGenerationState
import me.kafuuneko.rpclient.feature.storyeditor.ui.LocalStoryDraftAccess
import me.kafuuneko.rpclient.feature.storyeditor.ui.LocalStoryMarkdownEditorController
import me.kafuuneko.rpclient.feature.storyeditor.ui.MarkdownModeToolbarAction
import me.kafuuneko.rpclient.feature.storyeditor.ui.StoryDraftAccess
import me.kafuuneko.rpclient.feature.storyeditor.ui.StoryMarkdownEditorController
import me.kafuuneko.rpclient.feature.storyeditor.ui.StoryMarkdownPreview
import me.kafuuneko.rpclient.feature.storyeditor.ui.StoryTextEditor
import me.kafuuneko.rpclient.feature.storyeditor.ui.rememberStoryMarkdownController
import me.kafuuneko.rpclient.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** 验证搜索原文定位、区间提交和 Markdown 预览之间的集成。 */
class StoryMarkdownEditorTest {
    @get:Rule
    val compose = createComposeRule()

    /** 通过实际排版核对引用内有序任务的编号、勾选状态及去掉行内标记后的局部高亮。 */
    @Test
    fun quotedOrderedTaskShowsNumberCheckboxAndOnlyEditedText() {
        val source = "> 7. [x] 已**完成**\n> 8. [ ] 待办"
        val start = source.indexOf("完成")
        val document = StoryEditorDocument(
            storyId = 1,
            chapterId = 2,
            content = source,
            syncVersion = 1,
            latestEditedRange = StoryEditedTextRange(start, start + 2),
        )
        val controller = StoryMarkdownEditorController(enabled = true)
        compose.setContent {
            AppTheme(dynamicColor = false) {
                StoryMarkdownPreview(
                    document = document,
                    controller = controller,
                    isStreaming = false,
                    onCopyChapterDraft = {},
                    onCopyCodeBlock = {},
                )
            }
        }

        // 等待后台解析结果提交，编号与无障碍描述必须同时出现在预览中。
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("已完成", useUnmergedTree = true).fetchSemanticsNodes()
                .isNotEmpty()
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.onNodeWithText("7.", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("8.", useUnmergedTree = true).assertIsDisplayed()
        for (label in listOf(R.string.markdown_task_checked, R.string.markdown_task_unchecked)) {
            compose.onNodeWithContentDescription(context.getString(label), useUnmergedTree = true)
                .assertIsDisplayed()
        }
        // 正文加粗本身没有背景，只有编辑范围会额外获得高亮背景。
        val node = compose.onNodeWithText("已完成", useUnmergedTree = true).fetchSemanticsNode()
        val text = node.config[SemanticsProperties.Text].single()
        val highlights = text.spanStyles.filter { it.item.background != Color.Unspecified }
        assertEquals(listOf("完成"), highlights.map { text.text.substring(it.start, it.end) })
    }

    /** 搜索命中编辑后仍应留在原文，确认后展示最新提交的渲染内容。 */
    @Test
    fun searchEditKeepsSourceModeUntilConfirmation() {
        val initial = "Before **found** after"
        val draft = StoryDraft().apply { reset(initial) }
        val document = mutableStateOf(
            StoryEditorDocument(
                storyId = 1,
                chapterId = 2,
                content = initial,
                syncVersion = 0,
                draftVersion = draft.version,
                searchRange = StoryEditedTextRange(start = 9, end = 14),
            ),
        )
        val access = StoryDraftAccess(
            read = { StoryDraftSnapshot(draft.version, draft.snapshot()) },
            acceptsInput = { _, version -> version == draft.version },
            emitEdit = {
                check(it.version == draft.version && draft.apply(it.patch))
                document.value =
                    document.value.copy(draftVersion = draft.version, searchRange = null)
                draft.version
            },
            emitComposition = {},
        )
        lateinit var controller: StoryMarkdownEditorController
        compose.setContent {
            AppTheme(dynamicColor = false) {
                controller =
                    rememberStoryMarkdownController(document = document.value, enabled = true)
                CompositionLocalProvider(
                    LocalStoryDraftAccess provides access,
                    LocalStoryMarkdownEditorController provides controller,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        MarkdownModeToolbarAction()
                        StoryTextEditor(
                            modifier = Modifier.weight(1f),
                            document = document.value,
                            editable = true,
                            generationState = StoryGenerationState.Idle,
                            emit = {},
                        )
                    }
                }
            }
        }

        // 原文选择仍使用 Markdown 源下标，编辑变化同步到草稿。
        compose.runOnIdle {
            val editor = requireNotNull(controller.nativeScroll.view)
            assertEquals(9, editor.selectionStart)
            assertEquals(14, editor.selectionEnd)
            editor.text.replace(0, editor.length(), "**Revised** paragraph")
            assertEquals("**Revised** paragraph", draft.snapshot())
        }
        val confirm =
            InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.confirm)
        compose.onNodeWithText(confirm).performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Revised paragraph").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Revised paragraph").assertIsDisplayed()
        compose.runOnIdle { assertNull(controller.nativeScroll.view) }
    }
}
