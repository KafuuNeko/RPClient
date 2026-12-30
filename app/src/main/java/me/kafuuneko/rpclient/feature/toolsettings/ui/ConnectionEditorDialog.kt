@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package me.kafuuneko.rpclient.feature.toolsettings.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.toolsettings.presentation.KeyValueDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolHeadersMode
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsDialogState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsEditorMode
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.libs.agent.connection.ToolAuthMode
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpMethod
import me.kafuuneko.rpclient.model.LocalNetworkBannerState
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField


/** 渲染 HTTP 连接的新建、编辑与复制结构化表单，密钥正文始终与表单隔离。 */
@Composable
internal fun ConnectionEditorDialog(
    dialog: ToolSettingsDialogState.ConnectionEditor,
    localNetworkAction: LocalNetworkBannerState,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 根据编辑模式匹配标题，分段组合身份、认证、超时与高级键值表单。
    val titleRes = when (dialog.mode) {
        ToolSettingsEditorMode.Create -> R.string.tool_settings_create_connection_title
        ToolSettingsEditorMode.Edit -> R.string.tool_settings_edit_connection_title
        ToolSettingsEditorMode.Copy -> R.string.tool_settings_copy_connection_title
    }
    // 只在弹窗存活期间保存新输入的头值，进入替换已有头时预置首行便于直接填写。
    var headers by remember(dialog.id, dialog.headersMode) {
        mutableStateOf(
            if (dialog.savedHeaderNames.isNotEmpty() && dialog.headersMode == ToolHeadersMode.Replace) {
                listOf(KeyValueDraft())
            } else {
                emptyList()
            },
        )
    }
    AppDialogScaffold(
        onDismissRequest = { ToolSettingsUiIntent.DismissDialog.emit() },
        title = stringResource(titleRes),
        badgeIcon = Icons.Rounded.Dns,
        compactHeader = true,
        scrollableContent = true,
        confirmText = stringResource(R.string.save),
        dismissText = stringResource(R.string.cancel),
        confirmEnabled = !busy,
        isConfirmLoading = busy,
        onConfirm = { ToolSettingsUiIntent.SaveConnection(headers).emit() },
        onDismiss = { ToolSettingsUiIntent.DismissDialog.emit() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .widthIn(max = 520.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ConnectionIdentityFields(dialog = dialog, busy = busy, emit = emit)

            ConnectionAuthenticationFields(dialog = dialog, busy = busy, emit = emit)

            PageOutlinedTextField(
                value = dialog.timeoutSeconds,
                onValueChange = { ToolSettingsUiIntent.ChangeConnectionTimeout(it).emit() },
                label = { Text(stringResource(R.string.tool_settings_timeout_seconds)) },
                singleLine = true,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            if (localNetworkAction is LocalNetworkBannerState.Visible) {
                TextButton(
                    enabled = !busy,
                    onClick = { ToolSettingsUiIntent.AllowLocalNetwork().emit() },
                ) {
                    val label = if (localNetworkAction.openSettings) {
                        R.string.provider_lan_open_settings
                    } else R.string.tool_settings_lan_allow
                    Text(stringResource(label))
                }
            }

            ConnectionAdvancedFields(
                dialog = dialog, busy = busy, emit = emit,
                headers = headers, onHeadersChange = { headers = it },
            )

            dialog.errorRes?.let { resId ->
                ErrorMessageText(resId = resId)
            }
        }
    }
}


/** 连接身份与方法按表单草稿渲染，变更只发送 Intent。 */
@Composable
private fun ConnectionIdentityFields(
    dialog: ToolSettingsDialogState.ConnectionEditor,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit
) {
    PageOutlinedTextField(
        value = dialog.name,
        onValueChange = { ToolSettingsUiIntent.ChangeConnectionName(it).emit() },
        label = { Text(stringResource(R.string.tool_settings_connection_name_label)) },
        singleLine = true,
        enabled = !busy,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    )
    PageOutlinedTextField(
        value = dialog.url,
        onValueChange = { ToolSettingsUiIntent.ChangeConnectionUrl(it).emit() },
        label = { Text(stringResource(R.string.tool_settings_connection_url_label)) },
        placeholder = { Text("https://api.example.com/search") },
        singleLine = true,
        enabled = !busy,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    )

    // HTTP 方法单选胶囊行。
    DialogFieldLabel(text = stringResource(R.string.tool_settings_http_method))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ToolHttpMethod.all.forEach { method ->
            OptionChip(
                label = method,
                selected = dialog.method == method,
                enabled = !busy,
                onClick = { ToolSettingsUiIntent.SelectConnectionMethod(method).emit() },
            )
        }
    }
}

/** 认证表单不接触密钥正文，只展示绑定状态。 */
@Composable
private fun ConnectionAuthenticationFields(
    dialog: ToolSettingsDialogState.ConnectionEditor,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit
) {
    // 认证方式与认证头/查询参数名；密钥本身独立加密存储。
    DialogFieldLabel(text = stringResource(R.string.tool_settings_auth_mode))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ToolAuthMode.all.forEach { mode ->
            OptionChip(
                label = authModeLabel(mode),
                selected = dialog.authMode == mode,
                enabled = !busy,
                onClick = { ToolSettingsUiIntent.SelectConnectionAuthMode(mode).emit() },
            )
        }
    }
    if (dialog.authMode != ToolAuthMode.None) {
        PageOutlinedTextField(
            value = dialog.authHeader,
            onValueChange = { ToolSettingsUiIntent.ChangeConnectionAuthHeader(it).emit() },
            label = {
                Text(
                    text = stringResource(
                        id = if (dialog.authMode == ToolAuthMode.Query) {
                            R.string.tool_settings_auth_query_label
                        } else {
                            R.string.tool_settings_auth_header_label
                        },
                    ),
                )
            },
            singleLine = true,
            enabled = !busy,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(
                id = if (dialog.hasCredential) {
                    R.string.tool_settings_credential_bound
                } else {
                    R.string.tool_settings_auth_bind_after_save
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = if (dialog.hasCredential) {
                AccentEmeraldColor
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
    if (dialog.credentialRef != null) {
        TextButton(
            enabled = !busy,
            onClick = { ToolSettingsUiIntent.UnbindConnectionCredential.emit() },
        ) { Text(stringResource(R.string.tool_settings_credential_clear)) }
    }
}

/** 高级字段折叠只影响显示，不清除静态 Query 与请求头草稿。 */
@Composable
private fun ConnectionAdvancedFields(
    headers: List<KeyValueDraft>,
    onHeadersChange: (List<KeyValueDraft>) -> Unit,
    dialog: ToolSettingsDialogState.ConnectionEditor,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit
) {
    var showAdvanced by remember(dialog.id) {
        mutableStateOf(dialog.queryParams.isNotEmpty() || dialog.savedHeaderNames.isNotEmpty())
    }

    // 可折叠静态 Query 与静态请求头键值对表单。
    CollapsibleSectionHeader(
        title = stringResource(R.string.tool_settings_static_query_headers),
        expanded = showAdvanced,
        onToggle = { showAdvanced = !showAdvanced },
    )
    AnimatedVisibility(visible = showAdvanced) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            KeyValueListSection(
                title = stringResource(R.string.tool_settings_static_query),
                rows = dialog.queryParams,
                keyLabel = stringResource(R.string.tool_settings_key_label),
                valueLabel = stringResource(R.string.tool_settings_value_label),
                enabled = !busy,
                onAdd = { ToolSettingsUiIntent.AddConnectionQuery.emit() },
                onUpdate = { idx, key, value ->
                    ToolSettingsUiIntent.UpdateConnectionQuery(
                        index = idx,
                        key = key,
                        value = value
                    ).emit()
                },
                onRemove = { idx ->
                    ToolSettingsUiIntent.RemoveConnectionQuery(idx).emit()
                },
            )
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
            )
            ConnectionStaticHeadersSection(
                headers = headers,
                onHeadersChange = onHeadersChange,
                savedHeaderNames = dialog.savedHeaderNames,
                headersMode = dialog.headersMode,
                busy = busy,
                emit = emit,
            )
        }
    }
}

/** 渲染连接静态请求头区，区分已保存请求头的保留、清除与替换编辑态。 */
@Composable
private fun ConnectionStaticHeadersSection(
    headers: List<KeyValueDraft>,
    onHeadersChange: (List<KeyValueDraft>) -> Unit,
    savedHeaderNames: List<String>,
    headersMode: ToolHeadersMode,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 已保存请求头且处于保留或清除态时，收进卡片展示单一清晰状态与主次动作。
    if (savedHeaderNames.isNotEmpty() && headersMode != ToolHeadersMode.Replace) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DialogFieldLabel(text = stringResource(R.string.tool_settings_static_headers))
            SavedHeadersStatusCard(
                savedHeaderNames = savedHeaderNames,
                headersMode = headersMode,
                busy = busy,
                emit = emit,
            )
        }
        return
    }

    // 新建或替换态渲染可编辑键值对列表，替换已有头时在下方附紧凑撤销底栏。
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KeyValueListSection(
            title = stringResource(R.string.tool_settings_static_headers),
            rows = headers,
            keyLabel = stringResource(R.string.tool_settings_key_label),
            valueLabel = stringResource(R.string.tool_settings_value_label),
            enabled = !busy,
            onAdd = { onHeadersChange(headers + KeyValueDraft()) },
            onUpdate = { index, key, value ->
                onHeadersChange(
                    headers.toMutableList().apply {
                        this[index] = KeyValueDraft(key = key.take(128), value = value.take(2048))
                    },
                )
            },
            onRemove = { index ->
                onHeadersChange(headers.filterIndexed { idx, _ -> idx != index })
            },
        )
        if (savedHeaderNames.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        id = R.string.mcp_custom_headers_saved_summary,
                        formatArgs = arrayOf<Any>(
                            savedHeaderNames.size,
                            savedHeaderNames.joinToString(", "),
                        ),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        ToolSettingsUiIntent.ChangeHeadersMode(ToolHeadersMode.KeepExisting).emit()
                    },
                    enabled = !busy,
                ) {
                    Text(text = stringResource(R.string.credential_undo_change))
                }
            }
        }
    }
}

/** 渲染已保存请求头的浅底状态卡，与 MCP 编辑页的请求头处置样式保持一致。 */
@Composable
private fun SavedHeadersStatusCard(
    savedHeaderNames: List<String>,
    headersMode: ToolHeadersMode,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 卡片内仅展示当前生效的状态说明，避免同时并列“已保存”与“将清除”造成歧义。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = if (headersMode == ToolHeadersMode.Clear) {
                    stringResource(R.string.mcp_custom_headers_cleared_hint)
                } else {
                    stringResource(
                        id = R.string.mcp_custom_headers_saved_summary,
                        formatArgs = arrayOf<Any>(
                            savedHeaderNames.size,
                            savedHeaderNames.joinToString(", "),
                        ),
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // 使用流式按钮排布，突出替换主操作并以警示色区分清除。
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PageOutlinedButton(
                    onClick = {
                        ToolSettingsUiIntent.ChangeHeadersMode(ToolHeadersMode.Replace).emit()
                    },
                    enabled = !busy,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(text = stringResource(R.string.mcp_custom_headers_replace))
                }
                if (headersMode == ToolHeadersMode.KeepExisting) {
                    TextButton(
                        onClick = {
                            ToolSettingsUiIntent.ChangeHeadersMode(ToolHeadersMode.Clear).emit()
                        },
                        enabled = !busy,
                    ) {
                        Text(
                            text = stringResource(R.string.credential_clear),
                            color = MaterialTheme.colorScheme.error.copy(
                                alpha = if (busy) 0.38f else 1f,
                            ),
                        )
                    }
                } else {
                    TextButton(
                        onClick = {
                            ToolSettingsUiIntent.ChangeHeadersMode(ToolHeadersMode.KeepExisting)
                                .emit()
                        },
                        enabled = !busy,
                    ) {
                        Text(text = stringResource(R.string.credential_undo_change))
                    }
                }
            }
        }
    }
}
