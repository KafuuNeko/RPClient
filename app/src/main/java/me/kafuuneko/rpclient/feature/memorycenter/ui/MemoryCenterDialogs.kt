package me.kafuuneko.rpclient.feature.memorycenter.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterDialogState
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterSettingsState
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterUiIntent
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryRecallLimitField
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.dialog.NumericEditDialog
import me.kafuuneko.rpclient.ui.dialog.NumericEditQuickOption
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AccentIndigoColor
import me.kafuuneko.rpclient.ui.widgets.RpSettingsDivider
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpSettingsValueTile

/**
 * 统一分发记忆目录页的互斥弹窗（召回额度总览与单项数值编辑）。
 *
 * @param dialog 当前活跃弹窗状态
 * @param settings 普通回复全局召回额度配置
 * @param emit 提交弹窗交互意图
 */
@Composable
internal fun MemoryCenterDialogSwitch(
    dialog: MemoryCenterDialogState,
    settings: MemoryCenterSettingsState,
    emit: MemoryCenterUiIntent.() -> Unit,
) {
    // 同一时刻只允许一个弹窗接收确认，避免同时更新多项额度。
    when (dialog) {
        MemoryCenterDialogState.None -> Unit
        MemoryCenterDialogState.RecallLimits -> RecallLimitsDialog(
            settings = settings,
            emit = emit,
        )

        is MemoryCenterDialogState.EditLimit -> EditLimitDialog(
            dialog = dialog,
            emit = emit,
        )
    }
}

@Composable
private fun RecallLimitsDialog(
    settings: MemoryCenterSettingsState,
    emit: MemoryCenterUiIntent.() -> Unit,
) {
    // 将低频全局召回参数集中收纳于独立弹窗，避免挤占目录首屏空间。
    val summaryText = if (settings.recallEnabled) {
        stringResource(
            R.string.settings_memory_summary,
            settings.maxItems,
            settings.maxTokens,
        )
    } else {
        stringResource(R.string.settings_memory_summary_disabled)
    }
    AppDialogScaffold(
        onDismissRequest = { MemoryCenterUiIntent.DismissDialog.emit() },
        title = stringResource(R.string.memory_limits),
        subtitle = summaryText,
        badgeIcon = Icons.Rounded.Tune,
        compactHeader = true,
        confirmText = stringResource(R.string.close),
        dismissText = null,
        onConfirm = { MemoryCenterUiIntent.DismissDialog.emit() },
    ) {
        RpSettingsGroup {
            RpSettingsValueTile(
                icon = Icons.Rounded.Numbers,
                iconColor = AccentIndigoColor,
                iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
                title = stringResource(R.string.memory_max_items),
                subtitle = stringResource(R.string.memory_max_items_helper),
                value = stringResource(R.string.memory_count, settings.maxItems),
                onClick = {
                    MemoryCenterUiIntent.EditLimitClick(MemoryRecallLimitField.MaxItems).emit()
                },
            )
            RpSettingsDivider()
            RpSettingsValueTile(
                icon = Icons.Rounded.Memory,
                iconColor = AccentEmeraldColor,
                iconContainerColor = AccentEmeraldColor.copy(alpha = 0.14f),
                title = stringResource(R.string.memory_max_tokens),
                subtitle = stringResource(R.string.memory_max_tokens_helper),
                value = stringResource(R.string.prompt_inspector_item_tokens, settings.maxTokens),
                onClick = {
                    MemoryCenterUiIntent.EditLimitClick(MemoryRecallLimitField.MaxTokens).emit()
                },
            )
        }
    }
}

@Composable
private fun EditLimitDialog(
    dialog: MemoryCenterDialogState.EditLimit,
    emit: MemoryCenterUiIntent.() -> Unit,
) {
    // 按当前编辑字段准备标题、副标题与快捷选项。
    val title = when (dialog.field) {
        MemoryRecallLimitField.MaxItems -> stringResource(R.string.memory_max_items)
        MemoryRecallLimitField.MaxTokens -> stringResource(R.string.memory_max_tokens)
    }
    val subtitle = when (dialog.field) {
        MemoryRecallLimitField.MaxItems -> stringResource(R.string.memory_max_items_helper)
        MemoryRecallLimitField.MaxTokens -> stringResource(R.string.memory_max_tokens_helper)
    }
    val quickOptions = when (dialog.field) {
        MemoryRecallLimitField.MaxItems -> listOf(
            NumericEditQuickOption("0", "0"),
            NumericEditQuickOption("3", "3"),
            NumericEditQuickOption("6", "6"),
            NumericEditQuickOption("12", "12"),
            NumericEditQuickOption("20", "20"),
        )

        MemoryRecallLimitField.MaxTokens -> listOf(
            NumericEditQuickOption("0", "0"),
            NumericEditQuickOption("256", "256"),
            NumericEditQuickOption("512", "512"),
            NumericEditQuickOption("1024", "1024"),
            NumericEditQuickOption("2048", "2048"),
        )
    }
    // 复用公共整数编辑弹窗处理输入变更、确认与取消意图。
    NumericEditDialog(
        title = title,
        subtitle = subtitle,
        value = dialog.draft,
        decimalInput = false,
        quickOptions = quickOptions,
        onValueChange = { value -> MemoryCenterUiIntent.ChangeLimitDraft(value).emit() },
        onConfirm = { MemoryCenterUiIntent.ConfirmLimit.emit() },
        onDismiss = { MemoryCenterUiIntent.DismissDialog.emit() },
    )
}
