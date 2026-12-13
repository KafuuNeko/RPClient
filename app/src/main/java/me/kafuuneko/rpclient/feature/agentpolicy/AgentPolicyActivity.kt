package me.kafuuneko.rpclient.feature.agentpolicy

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyUiIntent
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyUiState
import me.kafuuneko.rpclient.feature.agentpolicy.ui.AgentPolicyLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent

/** 提供策略详情的页面宿主与入参，所有策略写入由 ViewModel 协调。 */
class AgentPolicyActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<AgentPolicyViewModel>()

    /**
     * 通过固定入参打开详情或创建草稿。
     *
     * @param savedInstanceState 系统保留的宿主恢复状态。
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mViewModel.emit(
            AgentPolicyUiIntent.Init(
                id = intent.getLongExtra(EXTRA_POLICY_ID, 0),
                createCopy = intent.getBooleanExtra(EXTRA_CREATE_COPY, false),
            ),
        )
    }

    /** 由宿主处理公共一次性事件。 */
    override fun getViewEventFlow() = mViewModel.viewEventFlow

    /** 展示详情并处理页面结束过渡。 */
    @Composable
    override fun ViewContent() {
        val state by mViewModel.uiStateFlow.collectAsState()
        LaunchedEffect(state) { if (state is AgentPolicyUiState.Finished) finish() }
        AgentPolicyLayout(uiState = state, emit = { mViewModel.emit(this) })
    }

    companion object {
        private const val EXTRA_POLICY_ID = "policy_id"
        private const val EXTRA_CREATE_COPY = "create_copy"

        /**
         * 将列表操作绑定到所选策略。
         *
         * @param id 策略的稳定标识。
         * @param createCopy 是否从已有策略创建独立副本。
         * @return 供策略编辑页读取的启动参数。
         */
        fun extras(id: Long, createCopy: Boolean): Bundle = Bundle().apply {
            putLong(EXTRA_POLICY_ID, id)
            putBoolean(EXTRA_CREATE_COPY, createCopy)
        }
    }
}
