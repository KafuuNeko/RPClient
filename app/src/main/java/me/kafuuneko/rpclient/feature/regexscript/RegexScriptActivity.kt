package me.kafuuneko.rpclient.feature.regexscript

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiIntent
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptViewEvent
import me.kafuuneko.rpclient.feature.regexscript.ui.RegexScriptLayout
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent
import me.kafuuneko.rpclient.libs.core.GetContentWithMimeTypes
import me.kafuuneko.rpclient.libs.core.IViewEvent
import me.kafuuneko.rpclient.libs.regex.RegexDestination
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType

/**
 * Regex 脚本管理、宿主绑定与调试页面宿主。
 *
 * Activity 只负责系统文件导入导出、剪贴板复制和页面关闭；业务与状态转换全部在 ViewModel 中完成。
 */
class RegexScriptActivity : CoreActivityWithEvent() {
    companion object {
        /**
         * 通过现有页面路由传递绑定对象，不传递脚本或权限。
         *
         * @param type 绑定对象的宿主类型。
         * @param id 宿主主键。
         * @return 仅包含路由所需类型和主键的参数包。
         */
        fun extras(type: RegexOwnerType, id: Long): Bundle = Bundle().apply {
            putString("regex_type", type.name)
            putLong("regex_id", id)
        }
    }

    private val mViewModel by viewModels<RegexScriptViewModel>()

    /** 打开系统文档选择器，并将选中的 JSON URI 交回 ViewModel。 */
    private val mImporter = registerForActivityResult(
        contract = GetContentWithMimeTypes(),
    ) { uri ->
        uri?.let { selectedUri -> mViewModel.emit(RegexScriptUiIntent.ImportJson(selectedUri)) }
    }

    /** 创建 JSON 文档，并将可写 URI 交回 ViewModel。 */
    private val mExporter = registerForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        uri?.let { selectedUri -> mViewModel.emit(RegexScriptUiIntent.ExportJson(selectedUri)) }
    }

    override fun getViewEventFlow() = mViewModel.viewEventFlow

    @Composable
    override fun ViewContent() {
        val state by mViewModel.uiStateFlow.collectAsState()
        LaunchedEffect(state) {
            if (state is RegexScriptUiState.Finished) finish()
        }
        RegexScriptLayout(state) { intent -> mViewModel.emit(intent) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = intent.getStringExtra("regex_type")?.let { typeName ->
            RegexDestination(
                type = RegexOwnerType.valueOf(typeName),
                id = intent.getLongExtra("regex_id", 0L),
            )
        }
        mViewModel.emit(RegexScriptUiIntent.Init(target))
    }

    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        when (viewEvent) {
            RegexScriptViewEvent.OpenImporter -> {
                mImporter.launch(arrayOf("application/json", "text/*"))
            }

            is RegexScriptViewEvent.OpenExporter -> mExporter.launch(viewEvent.fileName)
            is RegexScriptViewEvent.CopyText -> {
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("regex_output", viewEvent.text))
                super.onReceivedViewEvent(
                    AppViewEvent.PopupToastMessageByResId(R.string.copied_to_clipboard),
                )
            }

            else -> super.onReceivedViewEvent(viewEvent)
        }
    }
}
