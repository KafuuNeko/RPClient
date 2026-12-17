package me.kafuuneko.rpclient.feature.main

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.useridentity.UserIdentityActivity
import me.kafuuneko.rpclient.libs.room.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

/** 从独立用户身份设置页创建新身份并切回已有身份，校验两个选择均已提交。 */
class UserPersonaFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<UserIdentityActivity>()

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
