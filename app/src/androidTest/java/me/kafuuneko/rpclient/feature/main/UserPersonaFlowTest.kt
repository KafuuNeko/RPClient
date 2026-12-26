package me.kafuuneko.rpclient.feature.main

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.useridentity.UserIdentityActivity
import me.kafuuneko.rpclient.feature.useridentity.UserIdentityViewModel
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityUiIntent
import me.kafuuneko.rpclient.libs.memory.MemoryDraft
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

/** 从独立用户身份设置页创建新身份并切回已有身份，校验两个选择均已提交。 */
class UserPersonaFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<UserIdentityActivity>()

    /** 确认期间新增记忆会重新提示影响范围，取消后保留人设和记忆。 */
    @Test
    fun deletionRechecksNewMemoriesBeforeConfirmation() {
        val database = GlobalContext.get().get<AppDatabase>()
        val personas = database.getUserPersonaDao()
        val original = runBlocking { personas.active() }
        val name = "Review " + System.nanoTime()
        val characterId = runBlocking {
            database.getCharacterDao().insertOrReplace(
                Character(
                    name = "Review", avatar = "", characterTags = "[]", description = "",
                    personality = "", scenario = "", firstMessages = "", examplesOfDialogue = "",
                    postHistoryInstructions = "",
                )
            )
        }
        val deleteLabel = rule.activity.getString(R.string.persona_delete)
        val confirmLabel = rule.activity.getString(R.string.persona_delete_with_memories, 1)
        val warning = rule.activity.getString(R.string.persona_delete_memories, 1, 1, 0, 0)
        try {
            // 独立测试人设最初没有记忆，先打开普通确认框。
            rule.onNodeWithText(rule.activity.getString(R.string.persona_label)).performClick()
            rule.onNodeWithText(rule.activity.getString(R.string.persona_create)).performClick()
            rule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput(name)
            rule.onNodeWithText(rule.activity.getString(R.string.confirm)).performClick()
            rule.waitUntil(10_000) { runBlocking { personas.active().name } == name }
            val id = runBlocking { personas.active().id }
            rule.onNodeWithContentDescription(deleteLabel).performClick()
            val initial = rule.activity.getString(R.string.delete)
            rule.waitUntil(10_000) {
                rule.onAllNodes(hasText(initial)).fetchSemanticsNodes().isNotEmpty()
            }

            // 在确认框打开期间写入记忆，过期点击不能直接删除。
            val memory = runBlocking {
                GlobalContext.get().get<MemoryRepository>().save(
                    target = MemoryTarget.Character(characterId),
                    draft = MemoryDraft("Private detail", personaId = id),
                )
            }
            rule.onNodeWithText(initial).performClick()
            rule.waitUntil(10_000) {
                rule.onAllNodes(hasText(warning)).fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText("Private detail", substring = true).assertDoesNotExist()
            rule.onNodeWithText(rule.activity.getString(R.string.cancel)).performClick()
            assertEquals(id, runBlocking { personas.active().id })
            assertEquals(1, runBlocking { database.getMemoryDao().revisions(memory.ref.id).size })

            // 再次打开时必须明确确认删除记忆，随后验证级联才生效。
            rule.onNodeWithContentDescription(deleteLabel).performClick()
            rule.waitUntil(10_000) {
                rule.onAllNodes(hasText(confirmLabel)).fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText(confirmLabel).performClick()
            rule.waitUntil(10_000) { runBlocking { personas.find(id) == null } }
            assertEquals(0, runBlocking { database.getMemoryDao().revisions(memory.ref.id).size })
        } finally {
            runBlocking {
                personas.select(original.id)
                database.getCharacterDao().deleteCharacterById(characterId)
                personas.list().singleOrNull { it.name == name }?.let { personas.delete(it.id) }
            }
        }
    }

    /** 弹窗打开期间回到前台会同步最新记忆影响，默认人设被外部切换时自动收起过期弹窗。 */
    @Test
    fun resumeRefreshesOrDismissesStaleDeletionDialog() {
        val database = GlobalContext.get().get<AppDatabase>()
        val personas = database.getUserPersonaDao()
        val original = runBlocking { personas.active() }
        val name = "Resume " + System.nanoTime()
        val characterId = runBlocking {
            database.getCharacterDao().insertOrReplace(
                Character(
                    name = "Resume", avatar = "", characterTags = "[]", description = "",
                    personality = "", scenario = "", firstMessages = "", examplesOfDialogue = "",
                    postHistoryInstructions = "",
                )
            )
        }
        val deleteLabel = rule.activity.getString(R.string.persona_delete)
        val initial = rule.activity.getString(R.string.delete)
        val confirmLabel = rule.activity.getString(R.string.persona_delete_with_memories, 1)
        val warning = rule.activity.getString(R.string.persona_delete_memories, 1, 1, 0, 0)
        try {
            // 新建测试人设并打开无记忆删除确认框。
            rule.onNodeWithText(rule.activity.getString(R.string.persona_label)).performClick()
            rule.onNodeWithText(rule.activity.getString(R.string.persona_create)).performClick()
            rule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput(name)
            rule.onNodeWithText(rule.activity.getString(R.string.confirm)).performClick()
            rule.waitUntil(10_000) { runBlocking { personas.active().name } == name }
            val id = runBlocking { personas.active().id }
            rule.onNodeWithContentDescription(deleteLabel).performClick()
            rule.waitUntil(10_000) {
                rule.onAllNodes(hasText(initial)).fetchSemanticsNodes().isNotEmpty()
            }

            // 后台新增记忆后触发 Resume，弹窗直接切换为高风险记忆警示。
            runBlocking {
                GlobalContext.get().get<MemoryRepository>().save(
                    target = MemoryTarget.Character(characterId),
                    draft = MemoryDraft(body = "Background note", personaId = id),
                )
            }
            val vm = ViewModelProvider(rule.activity)[UserIdentityViewModel::class.java]
            rule.runOnUiThread { vm.emit(UserIdentityUiIntent.Resume) }
            rule.waitUntil(10_000) {
                rule.onAllNodes(hasText(warning)).fetchSemanticsNodes().isNotEmpty() &&
                    rule.onAllNodes(hasText(confirmLabel)).fetchSemanticsNodes().isNotEmpty()
            }

            // 外部切换默认人设后再次 Resume，过期弹窗应自动关闭以免误删。
            runBlocking { personas.select(original.id) }
            rule.runOnUiThread { vm.emit(UserIdentityUiIntent.Resume) }
            rule.waitUntil(10_000) {
                rule.onAllNodes(hasText(confirmLabel)).fetchSemanticsNodes().isEmpty()
            }
        } finally {
            runBlocking {
                personas.select(original.id)
                database.getCharacterDao().deleteCharacterById(characterId)
                personas.list().singleOrNull { it.name == name }?.let { personas.delete(it.id) }
            }
        }
    }

    /** 通过用户身份设置页下拉入口创建身份，再切回原默认项并验证删除确认流程。 */
    @Test
    fun settingsCreatesAndSwitchesDefaultPersona() {
        val database = GlobalContext.get().get<AppDatabase>()
        val dao = database.getUserPersonaDao()
        val original = runBlocking { dao.active() }
        val fixtureName = "Mira " + System.nanoTime()
        fun label(id: Int) = rule.activity.getString(id)
        try {
            // 从独立身份页完成创建，等待数据库与界面状态同步后再切换。
            rule.onNodeWithText(label(R.string.persona_label)).performClick()
            rule.onNodeWithText(label(R.string.persona_create)).performClick()
            rule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog()))
                .performTextInput(fixtureName)
            rule.onNodeWithText(label(R.string.confirm)).performClick()
            rule.waitUntil(10_000) { runBlocking { dao.active().name } == fixtureName }
            rule.onNodeWithText(label(R.string.persona_label)).performClick()
            rule.onNodeWithText(original.name).performClick()
            rule.waitUntil(10_000) { runBlocking { dao.active().id } == original.id }
            assertEquals(1, runBlocking { dao.list().count { it.name == fixtureName } })

            // 删除确认框支持取消；再次确认只删除当前选中的测试身份。
            rule.onNodeWithText(label(R.string.persona_label)).performClick()
            rule.onNodeWithText(fixtureName).performClick()
            rule.onNodeWithContentDescription(label(R.string.persona_delete)).performClick()
            rule.onNodeWithText(label(R.string.cancel)).performClick()
            assertEquals(fixtureName, runBlocking { dao.active().name })
            rule.onNodeWithContentDescription(label(R.string.persona_delete)).performClick()
            rule.onNodeWithText(label(R.string.delete)).performClick()
            rule.waitUntil(10_000) { runBlocking { dao.list().none { it.name == fixtureName } } }
        } finally {
            // 清理本用例创建的身份，避免影响后续共享应用进程的界面测试。
            runBlocking { dao.select(original.id) }
            database.openHelper.writableDatabase.execSQL(
                "DELETE FROM user_personas WHERE name = ?",
                arrayOf(fixtureName)
            )
        }
    }
}
