package me.kafuuneko.rpclient.feature.agentpolicy.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentLimitDraft
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentLimitField
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyUiIntent
import me.kafuuneko.rpclient.libs.agent.model.AgentPolicyLimits
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.RpNumberStepper
import me.kafuuneko.rpclient.ui.widgets.RpPanel
import me.kafuuneko.rpclient.ui.widgets.RpPercentageSlider
import me.kafuuneko.rpclient.ui.widgets.RpSectionHeader

/**
 * 向策略详情页主惰性列表追加页内运行限额分区。
 * - 将单次运行核心预算与群聊批次预算拆分为两张清晰卡片。
 * - 直接复用数值步进器与百分比滑块，修改即时回写草稿。
 */
internal fun LazyListScope.agentPolicyLimitsItems(
    draft: AgentLimitDraft,
    @StringRes errorRes: Int?,
    enabled: Boolean,
    editable: Boolean,
    emit: AgentPolicyUiIntent.() -> Unit,
) {
    val interactive = enabled && editable

    // 校验错误置顶提示，随后分卡呈现单次运行限额与群聊共享批次限额。
    if (errorRes != null) {
        item(key = "limits-error") {
            LimitsErrorBanner(errorRes = errorRes)
        }
    }

    item(key = "limits-core-panel") {
        CoreLimitsPanel(
            draft = draft,
            editable = editable,
            interactive = interactive,
            emit = emit,
        )
    }

    item(key = "limits-group-panel") {
        GroupLimitsPanel(
            draft = draft,
            interactive = interactive,
            emit = emit,
        )
    }
}

/** 就地展示限额保存校验失败提示。 */
@Composable
private fun LimitsErrorBanner(@StringRes errorRes: Int) {
    // 使用高对比错误容器突出展示限额范围异常，避免提示混入背景壁纸。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
        border = BorderStroke(
            width = 0.8.dp,
            color = MaterialTheme.colorScheme.error.copy(alpha = 0.40f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(errorRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

/** 渲染单次回复的轮次、调用、请求、Token、耗时、单工具超时与上下文压缩水位设置。 */
@Composable
private fun CoreLimitsPanel(
    draft: AgentLimitDraft,
    editable: Boolean,
    interactive: Boolean,
    emit: AgentPolicyUiIntent.() -> Unit,
) {
    RpPanel {
        // 右上角直接提供恢复默认入口，无需滚动到底部寻找按钮。
        RpSectionHeader(
            title = stringResource(R.string.agent_limits_title),
            action = if (editable) stringResource(R.string.agent_reset_defaults) else null,
            onAction = {
                if (interactive) AgentPolicyUiIntent.ResetDefaultLimits.emit()
            },
        )
        // 轮次、调用次数与模型请求次数限额。
        AgentLimitStepper(
            title = R.string.agent_limit_rounds,
            value = draft.rounds,
            field = AgentLimitField.Rounds,
            limits = AgentPolicyLimits.Rounds,
            enabled = interactive,
            emit = emit,
        )
        AgentLimitStepper(
            title = R.string.agent_limit_calls,
            value = draft.calls,
            field = AgentLimitField.Calls,
            limits = AgentPolicyLimits.Calls,
            enabled = interactive,
            emit = emit,
        )
        AgentLimitStepper(
            title = R.string.agent_limit_requests,
            value = draft.requests,
            field = AgentLimitField.Requests,
            limits = AgentPolicyLimits.Requests,
            enabled = interactive,
            emit = emit,
        )
        // Token 预算、主动执行时限与单工具超时。
        AgentLimitStepper(
            title = R.string.agent_limit_tokens,
            value = draft.tokens,
            field = AgentLimitField.Tokens,
            limits = AgentPolicyLimits.Tokens,
            enabled = interactive,
            emit = emit,
        )
        AgentLimitStepper(
            title = R.string.agent_limit_seconds,
            value = draft.seconds,
            field = AgentLimitField.Seconds,
            limits = AgentPolicyLimits.Seconds,
            enabled = interactive,
            emit = emit,
        )
        AgentLimitStepper(
            title = R.string.agent_limit_tool_seconds,
            value = draft.toolSeconds,
            field = AgentLimitField.ToolSeconds,
            limits = AgentPolicyLimits.ToolSeconds,
            enabled = interactive,
            emit = emit,
        )
        AgentCompressionLimit(
            watermark = draft.watermark,
            interactive = interactive,
            emit = emit,
        )
    }
}

/**
 * 压缩水位与核心限额共用操作权限。
 *
 * @param watermark 触发历史压缩的上下文占用百分比。
 * @param interactive 是否允许调整压缩阈值。
 * @param emit 将用户操作交回页面处理的回调。
 */
@Composable
private fun AgentCompressionLimit(
    watermark: String,
    interactive: Boolean,
    emit: AgentPolicyUiIntent.() -> Unit,
) {
    // 设置使用百分比，滑块与展示值必须共用同一限额区间。
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
    )
    RpPercentageSlider(
        title = stringResource(R.string.agent_limit_watermark),
        value = watermark.toIntOrNull() ?: AgentPolicyLimits.Watermark.default,
        valueRange = AgentPolicyLimits.Watermark.range,
        enabled = interactive,
        onValueChange = { value ->
            AgentPolicyUiIntent.ChangeLimit(AgentLimitField.Watermark, value.toString()).emit()
        },
    )
}

/** 渲染群聊共享批次的请求数、Token、自动批次数与活跃时间上限。 */
@Composable
private fun GroupLimitsPanel(
    draft: AgentLimitDraft,
    interactive: Boolean,
    emit: AgentPolicyUiIntent.() -> Unit,
) {
    RpPanel {
        RpSectionHeader(title = stringResource(R.string.group_chat))
        // 群聊成员共享同一批次的请求、Token、自动轮次与活跃时间预算。
        AgentLimitStepper(
            title = R.string.agent_limit_group_requests,
            value = draft.groupRequests,
            field = AgentLimitField.GroupRequests,
            limits = AgentPolicyLimits.GroupRequests,
            enabled = interactive,
            emit = emit,
        )
        AgentLimitStepper(
            title = R.string.agent_limit_group_tokens,
            value = draft.groupTokens,
            field = AgentLimitField.GroupTokens,
            limits = AgentPolicyLimits.GroupTokens,
            enabled = interactive,
            emit = emit,
        )
        AgentLimitStepper(
            title = R.string.agent_limit_auto_batches,
            value = draft.autoBatches,
            field = AgentLimitField.AutoBatches,
            limits = AgentPolicyLimits.AutoBatches,
            enabled = interactive,
            emit = emit,
        )
        AgentLimitStepper(
            title = R.string.agent_limit_group_seconds,
            value = draft.groupSeconds,
            field = AgentLimitField.GroupSeconds,
            limits = AgentPolicyLimits.GroupSeconds,
            enabled = interactive,
            emit = emit,
        )
    }
}


@Composable
private fun AgentLimitStepper(
    @StringRes title: Int, value: String, field: AgentLimitField, limits: AgentPolicyLimits,
    enabled: Boolean, emit: AgentPolicyUiIntent.() -> Unit,
) {
    RpNumberStepper(
        title = stringResource(title), value = value, enabled = enabled,
        min = limits.range.first, max = limits.max, step = limits.step,
        onValueChange = { AgentPolicyUiIntent.ChangeLimit(field, it).emit() },
    )
}
