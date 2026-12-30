package me.kafuuneko.rpclient.feature.storyeditor

import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.autofill.AutofillValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryEditorDocument
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryStreamingTail
import me.kafuuneko.rpclient.feature.storyeditor.ui.StoryEditText
import me.kafuuneko.rpclient.feature.storyeditor.ui.StoryNativeScroll
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.room.entity.StoryChapter
import me.kafuuneko.rpclient.libs.room.repository.StoryRepository
import me.kafuuneko.rpclient.testing.clickSelectionMenuItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

/** 通过真实故事页验证正文的自动填充隔离和剪贴板行为。 */
class StoryEditorPlatformTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val mContext get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val mStories get() = GlobalContext.get().get<StoryRepository>()

    /** 流式正则每次改写后，原生编辑框都应精确显示原稿和当前尾部。 */
    @Test
    fun rewrittenStreamReplacesOnlyTheTemporaryTail() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val draft =
                StoryEditorDocument(storyId = 1, chapterId = 1, content = "原文", syncVersion = 1)
            val editor = StoryEditText(mContext, draft.chapterId, null, StoryNativeScroll(), {}, {})
            val token = Any()
            // 同一草稿版本连续经历缩短、改写、清空和重新增长。
            for (text in listOf("初始正文", "短", "改", "更长的尾部", "", "新", "新段落")) {
                val tail = StoryStreamingTail(token, draft.content.length, text)
                editor.sync(draft.copy(streamingTail = tail), editable = false, viewport = null)
                assertEquals(draft.content + text, editor.text.toString())
            }
            editor.sync(draft, editable = true, viewport = null)
            assertEquals(draft.content, editor.text.toString())
        }
    }

    /** 填充值不进入正文，合法的手动输入仍能保存到当前章节。 */
    @Test
    fun autofillCannotReadOrReplaceTheStoryDraft() {
        val source = "A private story draft."
        val userEdit = " The author adds a line."
        withStoryEditor(source = source, markdown = false) { scenario, chapter ->
            // 等原生控件加载章节，直接执行系统可能调用的读取和填充入口。
            compose.waitUntil(10_000) {
                var ready = false
                scenario.onActivity { activity ->
                    ready = findEditor(activity.window.decorView)?.text?.toString() == source
                }
                ready
            }
            scenario.onActivity { activity ->
                val editor = requireNotNull(findEditor(activity.window.decorView))
                val viewModel = ViewModelProvider(activity)[StoryEditorViewModel::class.java]
                val autofillValue = editor.autofillValue
                editor.requestFocus()
                editor.selectAll()
                editor.autofill(AutofillValue.forText("Replacement supplied by Autofill."))
                assertNull(autofillValue)
                assertEquals(View.AUTOFILL_TYPE_NONE, editor.autofillType)
                assertEquals(source, editor.text.toString())
                assertEquals(source, viewModel.readDraft(chapter.id)?.content)

                // 通过实际 Editable 提交手动编辑，确认草稿版本及自动保存链路仍可用。
                editor.text.append(userEdit)
                viewModel.flushEditorDraft()
            }
            compose.waitUntil(5_000) {
                runBlocking {
                    mStories.getChapter(
                        chapter.storyId,
                        chapter.id
                    )?.content
                } == source + userEdit
            }
        }
    }

    /** Markdown 预览的整章复制包含未渲染的末段和原始 Markdown 标记。 */
    @Test
    fun copyChapterDraftIncludesSourceOutsideTheMarkdownViewport() {
        val first = "Before selected after."
        val last = "Last paragraph"
        val source = buildList {
            add("Before **selected** after.")
            repeat(72) { add("Separate story paragraph ${it + 1}") }
            add(last)
        }.joinToString(separator = "\n\n")
        withStoryEditor(source = source, markdown = true) { _, _ ->
            // 末段必须还未组合，这样才能区分整章复制和惰性列表选区。
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(first).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(last).assertDoesNotExist()
            val clipboard = compose.runOnIdle {
                mContext.getSystemService(ClipboardManager::class.java)
            }
            val previous = compose.runOnIdle { clipboard.primaryClip }
            try {
                // 普通复制保留所选渲染文字，整章操作则读取当前草稿的原文。
                selectWord(paragraph = first, offset = 9)
                compose.clickSelectionMenuItem(mContext.getString(android.R.string.copy))
                compose.waitUntil(5_000) {
                    compose.runOnIdle { clipboard.primaryClip?.getItemAt(0)?.text?.toString() } == "selected"
                }
                selectWord(paragraph = first, offset = 9)
                compose.clickSelectionMenuItem(mContext.getString(R.string.story_copy_draft))
                compose.waitUntil(5_000) {
                    compose.runOnIdle { clipboard.primaryClip?.getItemAt(0)?.text?.toString() } == source
                }
            } finally {
                // 优先还原测试前的剪贴板内容，旧版 Android 只能还原原有条目。
                compose.runOnIdle {
                    if (previous != null) clipboard.setPrimaryClip(previous)
                    else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) clipboard.clearPrimaryClip()
                }
            }
        }
    }

    /**
     * 从已持久化草稿打开编辑器，退出后清理测试故事并恢复预览偏好。
     * @param source 测试使用的章节正文。
     * @param markdown 是否从 Markdown 预览打开章节。
     * @param block 页面运行期间执行的操作。
     */
    private fun withStoryEditor(
        source: String,
        markdown: Boolean,
        block: (ActivityScenario<StoryEditorActivity>, StoryChapter) -> Unit,
    ) {
        val storyId = runBlocking { mStories.createStory(title = "Story platform fixture") }
        val previousMarkdown = AppModel.storyMarkdownRenderingEnabled
        try {
            // 通过仓库保存初始草稿，覆盖 Activity 从 Room 加载正文的路径。
            AppModel.storyMarkdownRenderingEnabled = markdown
            val chapter = runBlocking {
                val current = requireNotNull(mStories.getStoryEditorData(storyId)).currentChapter
                checkNotNull(
                    mStories.updateChapterDraft(
                        storyId = storyId,
                        chapterId = current.id,
                        expectedChapterRevision = current.contentRevision,
                        content = source,
                        continuationGuidance = "",
                    )
                )
                current
            }
            val intent = Intent(mContext, StoryEditorActivity::class.java)
                .putExtra(StoryEditorActivity.EXTRA_STORY_ID, storyId)
            ActivityScenario.launch<StoryEditorActivity>(intent).use { block(it, chapter) }
        } finally {
            AppModel.storyMarkdownRenderingEnabled = previousMarkdown
            runBlocking { mStories.deleteStory(storyId) }
        }
    }

    /** 按渲染后的字符位置打开原生选择菜单，避免依赖屏幕坐标。 */
    private fun selectWord(paragraph: String, offset: Int) {
        val layouts = mutableListOf<TextLayoutResult>()
        val text = compose.onNodeWithText(paragraph)
        text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        text.performTouchInput { longClick(layouts.single().getBoundingBox(offset).center) }
    }

    /** 在 Activity 当前挂载的视图中查找原文控件。 */
    private fun findEditor(view: View): StoryEditText? {
        if (view is StoryEditText) return view
        if (view !is ViewGroup) return null
        return (0 until view.childCount).firstNotNullOfOrNull { findEditor(view.getChildAt(it)) }
    }
}
