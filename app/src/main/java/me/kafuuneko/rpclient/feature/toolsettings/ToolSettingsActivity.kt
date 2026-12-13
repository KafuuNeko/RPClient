package me.kafuuneko.rpclient.feature.toolsettings

import android.content.ActivityNotFoundException
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsViewEvent
import me.kafuuneko.rpclient.feature.toolsettings.ui.ToolSettingsLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent
import me.kafuuneko.rpclient.libs.core.GetContentWithMimeTypes
import me.kafuuneko.rpclient.libs.core.IViewEvent
import me.kafuuneko.rpclient.ui.permission.launchLocalNetworkAccessRequest
import me.kafuuneko.rpclient.ui.permission.shouldShowLocalNetworkPermissionRationale

/** 工具管理宿主，只负责系统文档选择、页面状态收集及结束动作。 */
class ToolSettingsActivity : CoreActivityWithEvent() {
    companion object {
        const val OPEN_POLICY = "open_policy"
    }

    private val mLocalNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            publishLocalNetworkPermission()
        }

    /** 弹窗结束和从系统设置返回后使用实时授权状态。 */
    private fun publishLocalNetworkPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
        mViewModel.emit(
            ToolSettingsUiIntent.LocalNetworkPermissionChanged(
                showRationale = shouldShowLocalNetworkPermissionRationale(),
            )
        )
    }

    private val mViewModel by viewModels<ToolSettingsViewModel>()
    private val mImporter = registerForActivityResult(GetContentWithMimeTypes()) {
        mViewModel.emit(
            ToolSettingsUiIntent.ImportResult(it)
        )
    }
    private val mExporter =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
            mViewModel.emit(ToolSettingsUiIntent.ExportResult(it))
        }

    /**
     * 初始化页面，旋转时复用已有 ViewModel。
     *
     * @param savedInstanceState 系统保留的宿主恢复状态。
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mViewModel.emit(ToolSettingsUiIntent.Init(intent.getBooleanExtra(OPEN_POLICY, false)))
    }

    /** 回到工具设置时刷新策略详情中的变更。 */
    override fun onResume() {
        super.onResume()
        publishLocalNetworkPermission()
        mViewModel.emit(ToolSettingsUiIntent.Resume)
    }

    /** 由基类处理公共宿主事件。 */
    override fun getViewEventFlow() = mViewModel.viewEventFlow

    /** 展示状态树并在 Finished 后结束宿主。 */
    @Composable
    override fun ViewContent() {
        val state by mViewModel.uiStateFlow.collectAsState()
        LaunchedEffect(state) { if (state is ToolSettingsUiState.Finished) finish() }
        ToolSettingsLayout(uiState = state, emit = { mViewModel.emit(this) })
    }

    /**
     * 承载局域网授权和系统选择器，不解析或写入配置。
     *
     * @param viewEvent 需要由宿主执行的一次性操作。
     */
    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        // 局域网授权有独立的回调，不能按文件选择失败处理。
        if (viewEvent is ToolSettingsViewEvent.RequestLocalNetworkAccess) {
            launchLocalNetworkAccessRequest(
                openSettings = viewEvent.openSettings,
                launcher = mLocalNetworkPermission,
            )
            return
        }
        try {
            when (viewEvent) {
                ToolSettingsViewEvent.OpenImporter -> mImporter.launch(
                    arrayOf(
                        "application/json",
                        "text/*"
                    )
                )

                ToolSettingsViewEvent.OpenExporter -> mExporter.launch("http-tools.json")
                else -> super.onReceivedViewEvent(viewEvent)
            }
        } catch (error: ActivityNotFoundException) {
            // 无可用选择器时不会收到系统回调，按用户取消结束相应的导入或导出流程。
            when (viewEvent) {
                ToolSettingsViewEvent.OpenExporter -> mViewModel.emit(
                    ToolSettingsUiIntent.ExportResult(
                        null
                    )
                )

                ToolSettingsViewEvent.OpenImporter -> mViewModel.emit(
                    ToolSettingsUiIntent.ImportResult(
                        null
                    )
                )

                else -> throw error
            }
            Toast.makeText(this, R.string.file_picker_unavailable, Toast.LENGTH_LONG).show()
        }
    }
}
