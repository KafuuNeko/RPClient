package me.kafuuneko.rpclient.feature.worldbookedit

import android.content.Intent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.feature.worldbookedit.presentation.WorldBookEditUiState
import me.kafuuneko.rpclient.feature.worldbookentryedit.WorldBookEntryEditActivity
import me.kafuuneko.rpclient.feature.worldbookentryedit.WorldBookEntryEditViewModel
import me.kafuuneko.rpclient.feature.worldbookentryedit.presentation.WorldBookEntryEditUiIntent
import me.kafuuneko.rpclient.feature.worldbookentryedit.presentation.WorldBookEntryEditUiState
import me.kafuuneko.rpclient.libs.character.LorebookCodec
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository
import org.junit.Assert.assertEquals
import org.junit.Test
import org.koin.core.context.GlobalContext

/** 通过实际页面验证从书目摘要进入完整条目编辑的读写边界。 */
class WorldBookEditFlowTest {
    /** 同一扩展会同时进入底稿和独立扩展列，单列未超限时整行也可能超出游标窗口。 */
    @Test
    fun editingContentFromLargeBookPreservesImportedFields() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val books = GlobalContext.get().get<LorebookRepository>()
        val note = "海".repeat(410_000)
        val draft = LorebookCodec(Gson()).parseLorebook(
            """{"name":"Sky","entries":{"0":{"content":"moon","custom":42,"extensions":{"note":"$note"}}}}"""
        )
        val id = books.saveImport(draft)
        try {
            val bookIntent = Intent(context, WorldBookEditActivity::class.java)
                .putExtra(WorldBookEditActivity.EXTRA_LOREBOOK_ID, id)
            val entryId =
                ActivityScenario.launch<WorldBookEditActivity>(bookIntent).use { scenario ->
                    lateinit var model: WorldBookEditViewModel
                    scenario.onActivity {
                        model = ViewModelProvider(it)[WorldBookEditViewModel::class.java]
                    }
                    val state = withTimeout(10_000) {
                        model.uiStateFlow.filterIsInstance<WorldBookEditUiState.Normal>()
                            .first { it.form.id == id }
                    }
                    state.form.entries.single().id
                }

            // 详情页必须独立取回原始数据，不能保存列表中的空占位值。
            val entryIntent = Intent(context, WorldBookEntryEditActivity::class.java)
                .putExtra(WorldBookEntryEditActivity.EXTRA_LOREBOOK_ID, id)
                .putExtra(WorldBookEntryEditActivity.EXTRA_ENTRY_ID, entryId)
            ActivityScenario.launch<WorldBookEntryEditActivity>(entryIntent).use { scenario ->
                lateinit var model: WorldBookEntryEditViewModel
                scenario.onActivity {
                    model = ViewModelProvider(it)[WorldBookEntryEditViewModel::class.java]
                }
                withTimeout(10_000) {
                    val states =
                        model.uiStateFlow.filterIsInstance<WorldBookEntryEditUiState.Normal>()
                    val loaded = states.first { it.form.id == entryId }
                    assertEquals("moon", loaded.form.content)
                    model.emit(WorldBookEntryEditUiIntent.ChangeContent("sun"))
                    states.first { it.form.content == "sun" }
                    model.emit(WorldBookEntryEditUiIntent.SaveEntry)
                    model.uiStateFlow.first { it is WorldBookEntryEditUiState.Finished }
                }
            }
            val saved = requireNotNull(books.getEntryById(entryId))
            assertEquals("sun", saved.content)
            assertEquals(draft.entries.single().extensionsJson, saved.extensionsJson)
            assertEquals(draft.entries.single().rawJson, saved.rawJson)
        } finally {
            books.deleteLorebook(id)
        }
    }
}
