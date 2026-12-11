package me.kafuuneko.rpclient.feature.agentpolicy.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyDialogState
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyForm
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyTab
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyUiIntent
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyUiState
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentToolItem
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolGroup
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentIndigoColor
import me.kafuuneko.rpclient.ui.theme.AccentVioletColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppPageScaffold
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.PageButton
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpPanel
import me.kafuuneko.rpclient.ui.widgets.RpSegmentedTabs
import me.kafuuneko.rpclient.ui.widgets.RpSettingsDivider
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpSettingsSwitchTile
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor

/**
 * 策略独立详情与直接编辑页主入口。
 * - 将记忆权限、工具多选与运行限额全部收敛为页内直接编辑，消除二次弹窗跳转。
 * - 浏览内置默认策略时支持原地复制为自定义副本草稿。
 */
@Composable
internal fun AgentPolicyLayout(
    uiState: AgentPolicyUiState,
    emit: AgentPolicyUiIntent.() -> Unit,
) {
    val finished = uiState as? AgentPolicyUiState.Finished
    val state = finished?.previous ?: uiState
    val dispatch: AgentPolicyUiIntent.() -> Unit = if (finished == null) emit else ({})
    BackHandler(enabled = finished == null) { AgentPolicyUiIntent.Back.dispatch() }
    // 结束过渡态继续绘制上一帧内容并屏蔽交互，避免销毁宿主前出现闪白。
    AppPageScaffold(
        contentWindowInsets = WindowInsets(left = 0.dp),
        topBar = {
            AgentPolicyTopBar(state = state, emit = dispatch)
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .background(pageCanvasColor()),
        ) {
            when (state) {
                AgentPolicyUiState.Loading -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }

                AgentPolicyUiState.Failed -> {
                    AgentPolicyFailedCard(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 24.dp),
                        onBack = { AgentPolicyUiIntent.Back.dispatch() },
                    )
                }

                is AgentPolicyUiState.Normal -> {
                    AgentPolicyContent(state = state, emit = dispatch)
                }

                is AgentPolicyUiState.Finished -> Unit
            }
        }
    }
    if (state is AgentPolicyUiState.Normal && finished == null) {
        DialogSwitch(state = state, emit = emit)
    }
}

/** 渲染顶栏标题与保存/原地复制操作，保存期间展示顶部细进度条。 */
@Composable
private fun AgentPolicyTopBar(
    state: AgentPolicyUiState,
    emit: AgentPolicyUiIntent.() -> Unit,
) {
    // 新建页标题保持稳定，已有策略以名称标识当前编辑目标。
    val title = when {
        state !is AgentPolicyUiState.Normal -> stringResource(R.string.agent_policy_tab)
        state.builtin -> stringResource(R.string.agent_policy_default)
        state.creating -> stringResource(R.string.agent_policy_create)
        else -> state.form.name.ifBlank { stringResource(R.string.agent_policy_tab) }
    }
    Column {
        AppTopBar(
            title = title,
            onBack = { AgentPolicyUiIntent.Back.emit() },
            actions = {
                if (state is AgentPolicyUiState.Normal) {
                    if (state.builtin) {
                        IconButton(
                            onClick = { AgentPolicyUiIntent.DuplicateToCustom.emit() },
                            enabled = !state.saving,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = stringResource(R.string.copy),
                            )
                        }
                    } else {
                        val saveTextRes = when {
                            state.saving -> R.string.saving
                            state.creating -> R.string.create
                            else -> R.string.save
                        }
                        TextButton(
                            onClick = { AgentPolicyUiIntent.Save.emit() },
                            enabled = !state.saving && state.form.name.isNotBlank(),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = stringResource(saveTextRes))
                        }
                    }
                }
            },
        )
        if (state is AgentPolicyUiState.Normal && state.saving) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
}

/** 渲染策略主体表单，顶部承载身份或只读卡，下方以两段式选项卡切换权限与限额。 */
@Composable
private fun AgentPolicyContent(
    state: AgentPolicyUiState.Normal,
    emit: AgentPolicyUiIntent.() -> Unit,
) {
    val editable = !state.builtin
    val enabled = !state.saving
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    // 统一使用 RpLazyColumn 承载全页滚动，避免工具列表与外层表单产生嵌套滚动冲突。
    RpLazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 18.dp,
            top = 14.dp,
            end = 18.dp,
            bottom = bottomInset + 28.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "policy-identity") {
            if (state.builtin) {
                BuiltinReadOnlyCard(
                    description = stringResource(R.string.agent_balanced_desc),
                    enabled = enabled,
                    onDuplicate = { AgentPolicyUiIntent.DuplicateToCustom.emit() },
                )
            } else {
                PolicyNameCard(
                    name = state.form.name,
                    enabled = enabled,
                    onChangeName = { value -> AgentPolicyUiIntent.ChangeName(value).emit() },
                )
            }
        }

        item(key = "policy-tabs") {
            RpSegmentedTabs(
                tabs = AgentPolicyTab.entries,
                selectedTab = state.selectedTab,
                onTabSelected = { tab ->
                    if (enabled) AgentPolicyUiIntent.SelectTab(tab).emit()
                },
                tabLabel = { tab -> stringResource(tab.titleRes()) },
            )
        }

        when (state.selectedTab) {
            AgentPolicyTab.Permissions -> {
                item(key = "policy-permissions") {
                    PolicyPermissionsCard(
                        memoryReadOnly = state.form.memoryReadOnly,
                        autoPromoteMemory = state.form.autoPromoteMemory,
                        skipExternalConfirmation = state.form.skipExternalConfirmation,
                        enabled = enabled && editable,
                        emit = emit,
                    )
                }
                agentPolicyToolsItems(
                    form = state.form,
                    enabled = enabled,
                    editable = editable,
                    emit = emit,
                )
            }

            AgentPolicyTab.Limits -> {
                agentPolicyLimitsItems(
                    draft = state.form.limits,
                    errorRes = state.limitsErrorRes,
                    enabled = enabled,
                    editable = editable,
                    emit = emit,
                )
            }
        }
    }
}

/** 自定义策略名称卡片，放入统一内容面板以确保在壁纸透明模式下保持清晰对比。 */
@Composable
private fun PolicyNameCard(
    name: String,
    enabled: Boolean,
    onChangeName: (String) -> Unit,
) {
    // 面板内嵌套描边输入框，自动复用外层卡片模糊背景而非重复采样壁纸。
    RpPanel {
        PageOutlinedTextField(
            value = name,
            onValueChange = onChangeName,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text(stringResource(R.string.agent_policy_name)) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
        )
    }
}

/** 内置默认策略的紧凑只读状态栏，直接提供原地复制编辑入口。 */
@Composable
private fun BuiltinReadOnlyCard(
    description: String,
    enabled: Boolean,
    onDuplicate: () -> Unit,
) {
    // 用带底板的紧凑卡片替代裸浮提示文案，并直接内嵌复制自定义按钮。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
        ),
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RpIconBubble(
                icon = Icons.Rounded.Visibility,
                size = 36.dp,
            )
            Text(
                text = description,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            AppSurface(
                onClick = onDuplicate,
                enabled = enabled,
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(
                    width = 0.5.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                ),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = stringResource(R.string.copy),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/** 渲染记忆读写和联网工具确认的策略开关。 */
@Composable
private fun PolicyPermissionsCard(
    memoryReadOnly: Boolean,
    autoPromoteMemory: Boolean,
    skipExternalConfirmation: Boolean,
    enabled: Boolean,
    emit: AgentPolicyUiIntent.() -> Unit,
) {
    // 只读时保留已选的提升偏好，解除只读后继续沿用。
    RpSettingsGroup {
        RpSettingsSwitchTile(
            icon = Icons.Rounded.Lock,
            iconColor = AccentAmberColor,
            iconContainerColor = AccentAmberColor.copy(alpha = 0.14f),
            title = stringResource(R.string.agent_memory_read_only),
            subtitle = stringResource(R.string.agent_memory_read_only_desc),
            checked = memoryReadOnly,
            enabled = enabled,
            onCheckedChange = { checked ->
                AgentPolicyUiIntent.ToggleMemoryReadOnly(checked).emit()
            },
        )
        RpSettingsDivider()
        RpSettingsSwitchTile(
            icon = Icons.Rounded.AutoAwesome,
            iconColor = AccentVioletColor,
            iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
            title = stringResource(R.string.agent_auto_promote),
            subtitle = stringResource(R.string.agent_auto_promote_desc),
            checked = autoPromoteMemory,
            enabled = enabled && !memoryReadOnly,
            onCheckedChange = { checked ->
                AgentPolicyUiIntent.ToggleAutoPromote(checked).emit()
            },
        )
        RpSettingsDivider()
        RpSettingsSwitchTile(
            icon = Icons.Rounded.Language,
            iconColor = AccentIndigoColor,
            iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
            title = stringResource(R.string.agent_policy_skip_external_confirmation),
            subtitle = stringResource(R.string.agent_policy_skip_external_confirmation_desc),
            checked = skipExternalConfirmation,
            enabled = enabled,
            onCheckedChange = { checked ->
                AgentPolicyUiIntent.ToggleSkipExternalConfirmation(checked).emit()
            },
        )
    }
}

/** 策略加载失败时的错误卡片，保持与提示词预设列表一致的视觉容器与返回入口。 */
@Composable
private fun AgentPolicyFailedCard(
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
) {
    // 错误提示包裹在统一卡片表面中，确保壁纸模式下文字和返回按钮仍清晰可辨。
    AppCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 0.8.dp,
            color = MaterialTheme.colorScheme.error.copy(alpha = 0.30f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RpIconBubble(
                icon = Icons.Rounded.ErrorOutline,
                size = 48.dp,
                contentColor = MaterialTheme.colorScheme.error,
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
            )
            Text(
                text = stringResource(R.string.agent_policy_load_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            PageButton(
                onClick = onBack,
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = stringResource(R.string.back))
            }
        }
    }
}

/** 统一弹窗分发入口，仅承载未保存草稿的离开确认。 */
@Composable
private fun DialogSwitch(
    state: AgentPolicyUiState.Normal,
    emit: AgentPolicyUiIntent.() -> Unit,
) {
    when (state.dialog) {
        AgentPolicyDialogState.None -> Unit
        AgentPolicyDialogState.Discard -> AppDangerDialog(
            onDismissRequest = { AgentPolicyUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.unsaved_changes_title),
            message = stringResource(R.string.unsaved_changes_message),
            confirmText = stringResource(R.string.discard_changes),
            onConfirm = { AgentPolicyUiIntent.ConfirmDiscard.emit() },
        )
    }
}

/** 返回详情页分段标签对应的本地化标题。 */
private fun AgentPolicyTab.titleRes(): Int = when (this) {
    AgentPolicyTab.Permissions -> R.string.agent_policy_tab_permissions
    AgentPolicyTab.Limits -> R.string.agent_limits_title
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun AgentPolicyEditablePreview() {
    // 样例覆盖多领域分组以及只读规则对写记忆工具的提示。
    AppTheme(darkTheme = true, dynamicColor = false) {
        AgentPolicyLayout(
            uiState = AgentPolicyUiState.Normal(
                form = AgentPolicyForm(
                    name = "Custom Roleplay",
                    tools = listOf(
                        AgentToolItem(
                            id = "search_lore",
                            labelRes = R.string.agent_tool_search_lore,
                            group = ToolGroup.Lore,
                        ),
                        AgentToolItem(
                            id = "read_lore_entry",
                            labelRes = R.string.agent_tool_read_lore_entry,
                            group = ToolGroup.Lore,
                        ),
                        AgentToolItem(
                            id = "upsert_memory",
                            labelRes = R.string.agent_tool_upsert_memory,
                            group = ToolGroup.Memory,
                            writesMemory = true,
                        ),
                    ),
                    enabledToolIds = setOf("search_lore", "upsert_memory"),
                    memoryReadOnly = true,
                ),
                builtin = false,
                creating = false,
            ),
            emit = {},
        )
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun AgentPolicyLimitsPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        AgentPolicyLayout(
            uiState = AgentPolicyUiState.Normal(
                form = AgentPolicyForm(name = ""),
                builtin = true,
                creating = false,
                selectedTab = AgentPolicyTab.Limits,
            ),
            emit = {},
        )
    }
}
