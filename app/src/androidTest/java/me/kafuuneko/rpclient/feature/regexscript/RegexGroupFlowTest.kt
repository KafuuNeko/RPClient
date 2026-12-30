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
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.regexscript.model.RegexPatternFormat
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptDialogState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiIntent
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiState
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.regex.RegexFindMacroMode
import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.room.AppDatabase
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

/** 通过管理页创建组，在文档回调中模拟用户选择的本地文件。 */
class RegexGroupFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<RegexScriptActivity>()

    /** 实际编辑器应接受紧邻量词的查找宏，且区分纯正文与推理分区。 */
    @Test
    fun editorValidatesMacrosAndUsesTheSelectedBodyPlacement() {
        val repo = GlobalContext.get().get<RegexScriptRepository>()
        val id = runBlocking { repo.create("Macro fixture") }
        val vm =
            rule.runOnIdle { ViewModelProvider(rule.activity)[RegexScriptViewModel::class.java] }

        fun state() = vm.uiStateFlow.value as? RegexScriptUiState.Normal
        try {
            rule.waitUntil(10000) { state() != null }
            vm.emit(RegexScriptUiIntent.OpenGroup(id))
            vm.emit(RegexScriptUiIntent.CreateScript)
            rule.waitUntil(10000) { state()?.editor != null }
            // 样本宏不可为空，否则量词前缺少匹配对象。
            val original = requireNotNull(state()?.editor).draft
            val macro = original.copy(
                findRegex = "/{{user}}+{{char}}+{{persona}}+{{scenario}}+{{group}}+{{charIfNotGroup}}+/g",
                substituteRegex = RegexFindMacroMode.Raw.value,
            )
            vm.emit(RegexScriptUiIntent.UpdateDraft(macro))
            rule.waitUntil(10000) { state()?.editor?.draft == macro }
            assertEquals(null, state()?.editor?.validation?.findRegexError)
            // 单选推理时纯正文不应被替换，同时选中用户输入后应处理正文。
            val reasoning = original.copy(
                findRegex = "/tea/g", replaceString = "water",
                placements = setOf(RegexPlacement.Reasoning.value)
            )
            vm.emit(RegexScriptUiIntent.UpdateDraft(reasoning))
            vm.emit(RegexScriptUiIntent.ToggleEditorTest)
            vm.emit(RegexScriptUiIntent.ChangeEditorTestInput("tea"))
            rule.waitUntil(10000) { state()?.editor?.test?.output == "tea" }
            val both =
                reasoning.copy(placements = reasoning.placements + RegexPlacement.UserInput.value)
            vm.emit(RegexScriptUiIntent.UpdateDraft(both))
            rule.waitUntil(10000) { state()?.editor?.test?.output == "water" }
        } finally {
            runBlocking { repo.catalog().filter { it.id == id }.forEach { repo.delete(it) } }
        }
    }

    /** 写入失败后保留模板草稿，重试只保存一次，调试器与实际显示共用推理分区。 */
    @Test
    fun failedWriteKeepsTemplateDraftForRetry() {
        val koin = GlobalContext.get()
        val repo = koin.get<RegexScriptRepository>()
        val db = koin.get<AppDatabase>().openHelper.writableDatabase
        val vm =
            rule.runOnIdle { ViewModelProvider(rule.activity)[RegexScriptViewModel::class.java] }

        fun state() = vm.uiStateFlow.value as? RegexScriptUiState.Normal
        val id = runBlocking { repo.create("Retry fixture") }
        val trigger = "reject_regex_save_$id"
        try {
            // 从编辑器应用内置模板，使用包含推理和正文的完整回复试跑。
            rule.waitUntil(10000) { state() != null }
            vm.emit(RegexScriptUiIntent.OpenGroup(id))
            rule.waitUntil(10000) { state()?.group?.id == id }
            vm.emit(RegexScriptUiIntent.CreateScript)
            rule.waitUntil(10000) { state()?.editor != null }
            val template = RegexPatternFormat.TEMPLATES.single { it.id == "hide_think" }
            vm.emit(RegexScriptUiIntent.ApplyTemplate(template))
            val input = "<think>private</think>answer"
            vm.emit(RegexScriptUiIntent.ToggleEditorTest)
            vm.emit(RegexScriptUiIntent.ChangeEditorTestInput(input))
            rule.waitUntil(10000) { state()?.editor?.test?.output == "answer" }
            val draft = requireNotNull(state()?.editor).draft

            // 仅拒绝本组写入，等待失败提示，避免在异步保存开始前断言。
            db.execSQL(
                """CREATE TRIGGER $trigger BEFORE INSERT ON regex_entries
                   WHEN NEW.groupId=$id BEGIN SELECT RAISE(ABORT, 'fixture'); END"""
            )
            runBlocking {
                val failure = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(10000) { vm.viewEventFlow.first() }
                }
                vm.emit(RegexScriptUiIntent.SaveDraft)
                failure.await()
            }
            assertEquals(draft, state()?.editor?.draft)
            assertEquals(0, state()?.scripts?.size)
            db.execSQL("DROP TRIGGER $trigger")

            // 故障解除后，从同一编辑器重试并读取真实保存的脚本链。
            vm.emit(RegexScriptUiIntent.SaveDraft)
            rule.waitUntil(10000) { state()?.editor == null && state()?.scripts?.size == 1 }
            vm.emit(RegexScriptUiIntent.OpenDebugger)
            vm.emit(RegexScriptUiIntent.ChangeDebuggerInput(input))
            vm.emit(RegexScriptUiIntent.RunDebugger)
            rule.waitUntil(10000) { state()?.debugger?.result != null }
            val result = requireNotNull(state()?.debugger?.result)
            assertEquals("answer", result.finalText)
            assertEquals(null, result.steps.single().skipReason)
            // 重复选择保留结果，输入确有变化时清空，禁止复制旧输出。
            vm.emit(RegexScriptUiIntent.ChangeDebuggerInput(input))
            vm.emit(RegexScriptUiIntent.ToggleDebuggerAdvanced)
            rule.waitUntil(10000) { state()?.debugger?.advancedExpanded == true }
            assertEquals(result, state()?.debugger?.result)
            vm.emit(RegexScriptUiIntent.ChangeDebuggerInput("different"))
            rule.waitUntil(10000) { state()?.debugger?.input == "different" }
            assertEquals(null, state()?.debugger?.result)
        } finally {
            db.execSQL("DROP TRIGGER IF EXISTS $trigger")
            runBlocking { repo.catalog().filter { it.id == id }.forEach { repo.delete(it) } }
        }
    }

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

            // 另起无系统选择器的页面模型，模拟选择器期间取消、重试及选择变化。
            exportSelection(requireNotNull(state()?.group).id, output)
            val result = JSONObject(output.readText())
            assertEquals(7, result.getInt("extra"))
            assertFalse(result.has("groupId") || result.has("rowId"))
        } finally {
            input.delete()
            output.delete()
            runBlocking { repo.catalog().filter { it.name == name }.forEach { repo.delete(it) } }
        }
    }

    /** 模拟系统回调，点击时的单选决定输出形状，迟到的回调不得覆盖已有文件。 */
    private fun exportSelection(id: Long, output: File) {
        val store = ViewModelStore()
        val vm = rule.runOnIdle { RegexScriptViewModel().also { store.put("export", it) } }
        fun state() = vm.uiStateFlow.value as? RegexScriptUiState.Normal
        try {
            vm.emit(RegexScriptUiIntent.Init(null))
            vm.emit(RegexScriptUiIntent.OpenGroup(id))
            rule.waitUntil(10000) { state()?.scripts?.size == 1 }
            // 取消整组导出后重新单选，选择器返回前取消勾选。
            vm.emit(RegexScriptUiIntent.ExportClick)
            vm.emit(RegexScriptUiIntent.ExportJson(null))
            vm.emit(RegexScriptUiIntent.ToggleScriptSelection(requireNotNull(state()).scripts.single().rowId))
            rule.waitUntil(10000) { state()?.selected?.size == 1 }
            vm.emit(RegexScriptUiIntent.ExportClick)
            vm.emit(RegexScriptUiIntent.ClearScriptSelection)
            vm.emit(RegexScriptUiIntent.ExportJson(Uri.fromFile(output)))
            rule.waitUntil(10000) { output.length() > 0 && state()?.transferInProgress == false }
            // 已消费的快照不可再用，缺失时不创建新文档。
            val missing = File(output.parentFile, output.name + ".missing")
            runBlocking {
                val failure = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(10000) { vm.viewEventFlow.first() }
                }
                vm.emit(RegexScriptUiIntent.ExportJson(Uri.fromFile(missing)))
                val consumed = failure.await().consumeIfNotHandled { event ->
                    assertEquals(
                        AppViewEvent.PopupToastMessageByResId(R.string.regex_export_failed),
                        event
                    )
                }
                assertTrue(consumed)
            }
            assertFalse(missing.exists())
        } finally {
            rule.runOnIdle { store.clear() }
        }
    }
}
