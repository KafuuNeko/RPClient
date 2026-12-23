package me.kafuuneko.rpclient.feature.regexscript

import me.kafuuneko.rpclient.libs.regex.RegexDestination
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiIntent
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptViewEvent
import me.kafuuneko.rpclient.feature.regexscript.ui.RegexScriptLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent
import me.kafuuneko.rpclient.libs.core.GetContentWithMimeTypes
import me.kafuuneko.rpclient.libs.core.IViewEvent

/**
 * Regex 脚本管理页面宿主。
 *
 * Activity 只负责系统文件导入导出和页面关闭；脚本业务与状态转换全部在 ViewModel 中完成。
 */
class RegexScriptActivity : CoreActivityWithEvent() {
    companion object {
        /** 通过现有页面路由传递绑定对象，不传递脚本或权限。 */
        fun extras(type: RegexOwnerType, id: Long) = Bundle().apply {
            putString("regex_type", type.name)
            putLong("regex_id", id)
        }
    }

    private val mViewModel by viewModels<RegexScriptViewModel>()

    /** 打开系统文档选择器，并将选中的 JSON URI 交回 ViewModel。 */
    private val mImporter = registerForActivityResult(
        contract = GetContentWithMimeTypes(),
    ) { uri ->
        uri?.let { uri -> mViewModel.emit(RegexScriptUiIntent.ImportJson(uri)) }
    }

    /** 创建 JSON 文档，并将可写 URI 交回 ViewModel。 */
    private val mExporter = registerForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        uri?.let { uri -> mViewModel.emit(RegexScriptUiIntent.ExportJson(uri)) }
    }

    override fun getViewEventFlow() = mViewModel.viewEventFlow

    @Composable
    override fun ViewContent() {
        val state by mViewModel.uiStateFlow.collectAsState()
        LaunchedEffect(state) {
            if (state is RegexScriptUiState.Finished) finish()
        }
        RegexScriptLayout(state) { mViewModel.emit(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = intent.getStringExtra("regex_type")?.let {
            RegexDestination(RegexOwnerType.valueOf(it), intent.getLongExtra("regex_id", 0))
        }
        mViewModel.emit(RegexScriptUiIntent.Init(target))
    }

    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        when (viewEvent) {
            RegexScriptViewEvent.OpenImporter -> {
                mImporter.launch(arrayOf("application/json", "text/*"))
            }

            is RegexScriptViewEvent.OpenExporter -> mExporter.launch(viewEvent.fileName)
            else -> super.onReceivedViewEvent(viewEvent)
        }
    }
}
