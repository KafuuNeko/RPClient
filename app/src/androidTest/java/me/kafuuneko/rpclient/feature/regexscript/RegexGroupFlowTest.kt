package me.kafuuneko.rpclient.feature.regexscript

import android.net.Uri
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
import java.io.File
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptDialogState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiIntent
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiState
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

/** 通过管理页创建组，在文档回调中模拟用户选择的本地文件。 */
class RegexGroupFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<RegexScriptActivity>()

    @Test
    fun createImportAndExportSelectedEntry() {
        val name = "Fixture " + System.nanoTime()
        val repo = GlobalContext.get().get<RegexScriptRepository>()
        val vm =
            rule.runOnIdle { ViewModelProvider(rule.activity)[RegexScriptViewModel::class.java] }
        val input = File(rule.activity.cacheDir, name + ".json")
        val output = File(rule.activity.cacheDir, name + "-out.json")
        fun state() = vm.uiStateFlow.value as? RegexScriptUiState.Normal
        fun label(id: Int) = rule.activity.getString(id)
        try {
            // 使用实际对话框创建空组，等待 Room 刷新页面。
            rule.waitUntil(10000) { state() != null }
            rule.onNodeWithContentDescription(label(R.string.regex_new_group)).performClick()
            rule.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput(name)
            rule.onNodeWithText(label(R.string.confirm)).performClick()
            rule.waitUntil(10000) { state()?.group?.name == name }
            rule.activityRule.scenario.recreate()
            assertEquals(name, state()?.group?.name)

            // 未确认前默认新组，只有显式选择才会追加到刚刚创建的组。
            input.writeText("""{"id":"x","scriptName":"Example","findRegex":"/a/g","placement":[2],"extra":7}""")
            vm.emit(RegexScriptUiIntent.ImportJson(Uri.fromFile(input)))
            rule.waitUntil(10000) { state()?.dialogState is RegexScriptDialogState.GroupForm }
            assertEquals(
                null,
                (state()?.dialogState as RegexScriptDialogState.GroupForm).destination
            )
            // 导入框按文件名预填新组名，选择已有目标组时排除文本输入框本身。
            rule.onNode(
                hasText(name, substring = true) and
                    !hasSetTextAction() and
                    hasAnyAncestor(isDialog()),
            ).performClick()
            rule.onNodeWithText(label(R.string.confirm)).performClick()
            rule.waitUntil(10000) { state()?.scripts?.size == 1 }
            assertEquals(name, state()?.group?.name)

            // 单选导出保留未知字段，且没有本地标识。
            vm.emit(RegexScriptUiIntent.ToggleScriptSelection(requireNotNull(state()).scripts.single().rowId))
            rule.waitUntil(10000) { state()?.selected?.size == 1 }
            vm.emit(RegexScriptUiIntent.ExportJson(Uri.fromFile(output)))
            rule.waitUntil(10000) { output.length() > 0 && state()?.transferInProgress == false }
            val result = JSONObject(output.readText())
            assertEquals(7, result.getInt("extra"))
            assertFalse(result.has("groupId") || result.has("rowId"))
        } finally {
            input.delete()
            output.delete()
            runBlocking { repo.catalog().filter { it.name == name }.forEach { repo.delete(it) } }
        }
    }
}
