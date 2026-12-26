package me.kafuuneko.rpclient.feature.contentsearch

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.main.MainActivity
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.repository.ContentSearchRepository
import me.kafuuneko.rpclient.libs.search.SearchIndexState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

/** 真实 Compose 弹窗与 Activity 重建验证，不以 ViewModel 属性赋值替代用户流程。 */
class ContentSearchModeFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    /** 开关均需确认，旋转保留弹窗或任务，取消关闭不清理索引。 */
    @Test
    fun confirmationRotationCancellationAndDisableFollowPersistentLifecycle() = runBlocking {
        val database = GlobalContext.get().get<AppDatabase>()
        val index = GlobalContext.get().get<ContentSearchRepository>()
        index.disable()
        val character = database.getCharacterDao().insertOrReplace(
            data = Character(
                name = "Mode fixture",
                avatar = "",
                characterTags = "[]",
                description = "",
                personality = "",
                scenario = "",
                firstMessages = "[]",
                examplesOfDialogue = "",
                postHistoryInstructions = "",
            ),
        )
        val chat = database.getChatSessionDao().insertOrReplace(
            data = ChatSession(
                characterId = character,
                createTime = 1,
                latestTime = 1,
                lorebookEntrySet = "[]",
                title = "Mode fixture",
                userNote = "",
            ),
        )
        // 拆分大样本，避免主页恢复时读取单条预览超过 CursorWindow 容量。
        val content = "needle " + "雪".repeat(100_000)
        database.getChatMessageDao().insertOrReplaceAll(
            data = (0 until 80).map { position ->
                ChatMessage(
                    sessionId = chat,
                    createTime = position.toLong(),
                    source = ChatMessage.Source.User,
                    content = content,
                )
            },
        )
        try {
            rule.waitForIdle()
            rule.onNodeWithContentDescription(label(R.string.settings)).performClick()
            rule.onNode(hasScrollToIndexAction())
                .performScrollToNode(hasText(label(R.string.content_search_index_title)))
            toggleIndex()
            assertEquals(SearchIndexState.Disabled, index.indexState.value)
            capture("search-mode-confirm.png")
            click(R.string.cancel)
            rule.onNodeWithText(label(R.string.content_search_index_confirm_title))
                .assertDoesNotExist()
            toggleIndex()
            click(R.string.confirm)
            rule.waitUntil(timeoutMillis = 10_000) { index.indexState.value is SearchIndexState.Building }
            // 重建页面不启动第二个构建；返回与取消必须进入真实清理流程。
            rule.activityRule.scenario.recreate()
            waitForDialog(R.string.cancel)
            capture("search-mode-building.png")
            pressBack()
            rule.waitUntil(timeoutMillis = 30_000) { index.indexState.value == SearchIndexState.Disabled }
            assertEquals(0L, database.getContentSearchDao().indexedSourceCount())
            database.getChatMessageDao().deleteMessagesBySessionId(chat)
            database.getChatMessageDao().insertOrReplace(
                data = ChatMessage(
                    sessionId = chat,
                    createTime = 1,
                    source = ChatMessage.Source.User,
                    content = "needle",
                ),
            )
            toggleIndex()
            click(R.string.confirm)
            rule.waitUntil(timeoutMillis = 15_000) { index.indexState.value == SearchIndexState.Ready }
            capture("search-mode-enabled.png")
            val indexedCount = database.getContentSearchDao().indexedSourceCount()
            assertTrue(indexedCount > 0L)
            // 关闭前显示确认，旋转与取消都不能启动持久清理。
            toggleIndex(enabled = true)
            assertEquals(SearchIndexState.Ready, index.indexState.value)
            assertEquals(indexedCount, database.getContentSearchDao().indexedSourceCount())
            rule.activityRule.scenario.recreate()
            waitForDialog(R.string.content_search_index_disable_confirm_title)
            capture("search-mode-disable-confirm.png")
            click(R.string.cancel)
            rule.onNodeWithText(label(R.string.content_search_index_disable_confirm_title))
                .assertDoesNotExist()
            assertEquals(SearchIndexState.Ready, index.indexState.value)
            assertEquals(indexedCount, database.getContentSearchDao().indexedSourceCount())
            // 返回与取消具有相同效果；只有确认按钮才能进入清理。
            toggleIndex(enabled = true)
            pressBack()
            rule.onNodeWithText(label(R.string.content_search_index_disable_confirm_title))
                .assertDoesNotExist()
            assertEquals(SearchIndexState.Ready, index.indexState.value)
            assertEquals(indexedCount, database.getContentSearchDao().indexedSourceCount())
            toggleIndex(enabled = true)
            click(R.string.confirm)
            rule.waitUntil(timeoutMillis = 15_000) { index.indexState.value == SearchIndexState.Disabled }
            assertEquals(0L, database.getContentSearchDao().indexedSourceCount())
            capture("search-mode-disabled.png")
            // 设置完成后从首页进入搜索，页内不再出现加速开关或更多菜单。
            pressBack()
            rule
                .onNodeWithContentDescription(label(R.string.content_search_title))
                .performScrollTo()
                .performClick()
            rule.waitUntil(timeoutMillis = 10_000) {
                rule
                    .onAllNodes(hasSetTextAction())
                    .fetchSemanticsNodes(atLeastOneRootRequired = false)
                    .isNotEmpty()
            }
            rule.onNodeWithText(label(R.string.content_search_index_title)).assertDoesNotExist()
            rule.onNodeWithContentDescription(label(R.string.content_search_index_title))
                .assertDoesNotExist()
            capture("search-without-more-menu.png")
        } finally {
            index.disable()
            database.openHelper.writableDatabase.execSQL(
                "DELETE FROM character WHERE id = ?",
                arrayOf(character)
            )
        }
    }

    private fun label(id: Int): String = rule.activity.getString(id)

    /**
     * 等待开关实际进入视口，点击后核实本次操作对应的确认弹窗。
     * @param enabled 点击前开关的预期状态。
     */
    private fun toggleIndex(enabled: Boolean = false) {
        rule.onNodeWithText(label(R.string.content_search_index_title)).performScrollTo()
            .performClick()
        waitForDialog(
            if (enabled) R.string.content_search_index_disable_confirm_title
            else R.string.content_search_index_confirm_title,
        )
    }

    /**
     * 页面重建与弹窗获得焦点发生在不同帧，等到目标控件可见且宿主已交出焦点。
     * @param id 当前弹窗中的标题或操作文本。
     */
    private fun waitForDialog(id: Int) {
        val host = rule.activity
        val node = rule.onNodeWithText(label(id))
        rule.waitUntil(timeoutMillis = 10_000) {
            node.isDisplayed() && rule.runOnUiThread { !host.hasWindowFocus() }
        }
        node.assertIsDisplayed()
    }

    /** 将返回键交给当前焦点窗口，避免 Espresso 在弹窗打开时等待底层 Activity 获得焦点。 */
    private fun pressBack() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        rule.waitForIdle()
    }

    private fun click(id: Int) {
        rule.onNodeWithText(label(id)).performClick()
        rule.waitForIdle()
    }

    private fun capture(name: String) {
        rule.waitForIdle()
        SystemClock.sleep(350)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        instrumentation.targetContext.cacheDir.resolve(name).outputStream().use { output ->
            bitmap.compress(
                Bitmap.CompressFormat.PNG,
                100,
                output,
            )
        }
        bitmap.recycle()
    }
}
