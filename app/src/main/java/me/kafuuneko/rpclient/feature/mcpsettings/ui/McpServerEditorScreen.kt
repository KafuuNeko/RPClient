package me.kafuuneko.rpclient.feature.mcpsettings.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsPageState
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsUiIntent
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpSecretEditMode
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpTransportType
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.PageLinearProgressIndicator
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpPanel
import me.kafuuneko.rpclient.ui.widgets.RpSectionHeader
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor
import me.kafuuneko.rpclient.ui.widgets.pageFilterChipColors

/**
 * MCP 服务器新增/编辑全屏表单页，遵循模型配置编辑页的分组卡片范式。
 * - API 密钥与自定义请求头值仅留存于本地瞬态 remember，不进入 UiState 或 SavedState。
 * - 显式支持 Streamable HTTP 与旧版 SSE 传输方式选择。
 *
 * @param state 当前编辑表单子状态。
 * @param busy 是否有进行中的保存任务。
 * @param emit 用户交互意图回调。
 */
@Composable
internal fun McpServerEditorScreen(
    state: McpSettingsPageState.Editor,
    busy: Boolean,
    emit: McpSettingsUiIntent.() -> Unit,
) {
    // 敏感认证输入仅存活于当前组合实例，离开编辑页即释放。
    var urlInput by remember(state.existingId) { mutableStateOf(state.url) }
    var bearerInput by remember(state.existingId) { mutableStateOf("") }
    var bearerVisible by remember(state.existingId) { mutableStateOf(value = false) }
    var headerRows by remember(state.existingId) {
        mutableStateOf<List<Pair<String, String>>>(emptyList())
    }
    var headersExpanded by remember(state.existingId) {
        mutableStateOf(state.existingHeaderNames.isNotEmpty())
    }

    // 保存时表单可能停在请求头区域，确保顶部的校验提示进入视口。
    val listState = rememberLazyListState()
    LaunchedEffect(key1 = state.validationError, key2 = busy) {
        if (!busy && state.validationError != null) listState.scrollToItem(0)
    }
    val canSave = !busy && state.name.isNotBlank() && urlInput.isNotBlank()
    val submitSave = {
        McpSettingsUiIntent.SaveEditor(
            url = urlInput,
            bearerValue = bearerInput,
            customHeaders = headerRows,
        ).emit()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor()),
    ) {
        AppTopBar(
            title = stringResource(
                id = if (state.isEditing) R.string.mcp_edit_server else R.string.mcp_add_server,
            ),
            onBack = { McpSettingsUiIntent.Back.emit() },
            actions = {
                TextButton(
                    onClick = submitSave,
                    enabled = canSave,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.save),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
        )
        if (busy) {
            PageLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        RpLazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom),
                ),
            contentPadding = PaddingValues(
                start = 18.dp,
                top = 14.dp,
                end = 18.dp,
                bottom = 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            state.validationError?.let { error ->
                item(key = "editor-error") {
                    McpErrorBanner(error = error)
                }
            }

            item(key = "editor-basic") {
                EditorBasicPanel(
                    state = state,
                    urlInput = urlInput,
                    onUrlChange = { text ->
                        urlInput = text
                        McpSettingsUiIntent.ChangeEditorUrl(text).emit()
                    },
                    busy = busy,
                    emit = emit,
                )
            }

            item(key = "editor-auth") {
                EditorAuthAndHeadersPanel(
                    state = state,
                    busy = busy,
                    bearerInput = bearerInput,
                    bearerVisible = bearerVisible,
                    onBearerChange = { bearerInput = it },
                    onToggleBearerVisible = { bearerVisible = !bearerVisible },
                    headersExpanded = headersExpanded,
                    onToggleHeadersExpanded = { headersExpanded = !headersExpanded },
                    headerRows = headerRows,
                    onHeaderRowsChange = { headerRows = it },
                    emit = emit,
                )
            }
        }
    }
}

/** 基本信息面板：名称、传输方式选择器与服务器地址。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorBasicPanel(
    state: McpSettingsPageState.Editor,
    urlInput: String,
    onUrlChange: (String) -> Unit,
    busy: Boolean,
    emit: McpSettingsUiIntent.() -> Unit,
) {
    // 同一服务器可提供不同的协议端点，地址示例需与当前选项一致。
    val urlPlaceholder = when (state.transport) {
        McpTransportType.StreamableHttp -> "https://example.com/mcp"
        McpTransportType.LegacySse -> "https://example.com/sse"
    }

    RpPanel {
        RpSectionHeader(title = stringResource(R.string.basic_info))

        PageOutlinedTextField(
            value = state.name,
            onValueChange = { text -> McpSettingsUiIntent.ChangeEditorName(text).emit() },
            label = { Text(stringResource(R.string.name)) },
            placeholder = { Text(stringResource(R.string.mcp_server_name_example)) },
            singleLine = true,
            enabled = !busy,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.mcp_transport_label),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                McpTransportType.entries.forEach { option ->
                    PageFilterChip(
                        selected = state.transport == option,
                        onClick = { McpSettingsUiIntent.SelectEditorTransport(option).emit() },
                        enabled = !busy,
                        shape = RoundedCornerShape(10.dp),
                        label = {
                            Text(
                                text = option.label(),
                                maxLines = 1,
                                softWrap = false,
                            )
                        },
                        colors = pageFilterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(
                                alpha = 0.72f,
                            ),
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    )
                }
            }
        }

        // 切换协议时保留用户填写的地址，示例只作占位提示；查询参数控制紧随地址栏成组。
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PageOutlinedTextField(
                value = urlInput,
                onValueChange = onUrlChange,
                label = { Text(stringResource(R.string.mcp_server_url_label)) },
                placeholder = { Text(urlPlaceholder) },
                singleLine = true,
                enabled = !busy,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
            )
            if (state.hasExistingQuery) {
                QueryModeControls(
                    mode = state.queryMode,
                    busy = busy,
                    onModeChange = { mode ->
                        // 显式撤销替换时一并丢弃临时参数，页面重建后也可恢复为保留模式。
                        if (mode == McpSecretEditMode.KeepExisting) onUrlChange(state.url)
                        McpSettingsUiIntent.ChangeQueryMode(mode).emit()
                    },
                )
            }
        }
    }
}

/** 只展示查询参数是否存在，视觉与同页的密钥及请求头处置区保持一致。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QueryModeControls(
    mode: McpSecretEditMode,
    busy: Boolean,
    onModeChange: (McpSecretEditMode) -> Unit,
) {
    // 保留或清除态收进浅底圆角卡，突出替换主操作并用警示色标注清除动作。
    if (mode != McpSecretEditMode.Replace) {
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
                    text = stringResource(
                        id = if (mode == McpSecretEditMode.Clear) {
                            R.string.mcp_query_clear
                        } else {
                            R.string.mcp_query_keep
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // 使用流式按钮排布，避免多语言长文案在窄屏挤压溢出。
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PageOutlinedButton(
                        onClick = { onModeChange(McpSecretEditMode.Replace) },
                        enabled = !busy,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(text = stringResource(R.string.credential_replace))
                    }
                    if (mode == McpSecretEditMode.KeepExisting) {
                        TextButton(
                            onClick = { onModeChange(McpSecretEditMode.Clear) },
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
                            onClick = { onModeChange(McpSecretEditMode.KeepExisting) },
                            enabled = !busy,
                        ) {
                            Text(text = stringResource(R.string.credential_undo_change))
                        }
                    }
                }
            }
        }
        return
    }

    // 替换态收敛为紧凑底栏，在地址栏下方提示输入位置并提供一键撤销。
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.mcp_error_empty_query_replacement),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = { onModeChange(McpSecretEditMode.KeepExisting) },
            enabled = !busy,
        ) {
            Text(text = stringResource(R.string.credential_undo_change))
        }
    }
}

/**
 * 认证与请求头面板：隔离已有密钥正文，同时支持新增/替换与结构化自定义头编辑。
 *
 * @param state 当前服务器的编辑草稿。
 * @param busy 是否正在处理后台操作。
 * @param bearerInput 本次编辑期间临时输入的密钥。
 * @param bearerVisible 是否明文显示当前输入。
 * @param onBearerChange 更新临时密钥输入的回调。
 * @param onToggleBearerVisible 切换密钥显示方式的回调。
 * @param headersExpanded 是否展开自定义请求头。
 * @param onToggleHeadersExpanded 切换请求头编辑区的回调。
 * @param headerRows 本次替换时临时编辑的请求头行。
 * @param onHeaderRowsChange 同步临时请求头草稿的回调。
 * @param emit 将用户操作交回页面处理的回调。
 */
@Composable
private fun EditorAuthAndHeadersPanel(
    state: McpSettingsPageState.Editor,
    busy: Boolean,
    bearerInput: String,
    bearerVisible: Boolean,
    onBearerChange: (String) -> Unit,
    onToggleBearerVisible: () -> Unit,
    headersExpanded: Boolean,
    onToggleHeadersExpanded: () -> Unit,
    headerRows: List<Pair<String, String>>,
    onHeaderRowsChange: (List<Pair<String, String>>) -> Unit,
    emit: McpSettingsUiIntent.() -> Unit,
) {
    // 已保存信息与本次新输入分开传递，避免重组时回填原密钥。
    RpPanel {
        RpSectionHeader(title = stringResource(R.string.mcp_auth_and_headers_section))

        BearerCredentialSection(
            hasExistingBearer = state.hasExistingBearer,
            bearerMode = state.bearerMode,
            bearerInput = bearerInput,
            bearerVisible = bearerVisible,
            busy = busy,
            onBearerChange = onBearerChange,
            onToggleBearerVisible = onToggleBearerVisible,
            emit = emit,
        )

        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        )

        CustomHeadersSection(
            existingHeaderNames = state.existingHeaderNames,
            headersMode = state.headersMode,
            expanded = headersExpanded,
            busy = busy,
            headerRows = headerRows,
            onToggleExpanded = onToggleHeadersExpanded,
            onHeaderRowsChange = onHeaderRowsChange,
            emit = emit,
        )
    }
}

/**
 * Bearer API 密钥控件：编辑已有连接时支持保留、替换或清除，新建时直接输入。
 *
 * @param hasExistingBearer 本机是否已有可保留的密钥。
 * @param bearerMode 保存时对原密钥的处置方式。
 * @param bearerInput 本次编辑期间临时输入的密钥。
 * @param bearerVisible 是否明文显示当前输入。
 * @param busy 是否正在处理后台操作。
 * @param onBearerChange 更新临时密钥输入的回调。
 * @param onToggleBearerVisible 切换密钥显示方式的回调。
 * @param emit 将用户操作交回页面处理的回调。
 */
@Composable
private fun BearerCredentialSection(
    hasExistingBearer: Boolean,
    bearerMode: McpSecretEditMode,
    bearerInput: String,
    bearerVisible: Boolean,
    busy: Boolean,
    onBearerChange: (String) -> Unit,
    onToggleBearerVisible: () -> Unit,
    emit: McpSettingsUiIntent.() -> Unit,
) {
    // 保留或清除时只展示已保存状态，切换为替换后才接收新值。
    if (hasExistingBearer && bearerMode != McpSecretEditMode.Replace) {
        AppSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
            border = BorderStroke(
                width = 0.6.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
            ),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Key,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.mcp_api_key_label),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = stringResource(
                        id = if (bearerMode == McpSecretEditMode.Clear) {
                            R.string.mcp_api_key_cleared_hint
                        } else {
                            R.string.mcp_api_key_keep_hint
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PageOutlinedButton(
                        onClick = { McpSettingsUiIntent.StartReplaceBearer.emit() },
                        enabled = !busy,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(text = stringResource(R.string.credential_replace))
                    }
                    if (bearerMode == McpSecretEditMode.KeepExisting) {
                        TextButton(
                            onClick = { McpSettingsUiIntent.ClearBearer.emit() },
                            enabled = !busy,
                        ) {
                            Text(
                                text = stringResource(R.string.credential_clear),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    } else {
                        TextButton(
                            onClick = { McpSettingsUiIntent.KeepExistingBearer.emit() },
                            enabled = !busy,
                        ) {
                            Text(text = stringResource(R.string.credential_undo_change))
                        }
                    }
                }
            }
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PageOutlinedTextField(
            value = bearerInput,
            onValueChange = onBearerChange,
            label = { Text(stringResource(R.string.mcp_api_key_label)) },
            placeholder = { Text(stringResource(R.string.mcp_api_key_placeholder)) },
            singleLine = true,
            enabled = !busy,
            visualTransformation = if (bearerVisible) {
                VisualTransformation.None
            } else {
                PasswordVisualTransformation()
            },
            trailingIcon = {
                IconButton(onClick = onToggleBearerVisible, enabled = !busy) {
                    Icon(
                        imageVector = if (bearerVisible) {
                            Icons.Rounded.VisibilityOff
                        } else {
                            Icons.Rounded.Visibility
                        },
                        contentDescription = stringResource(
                            id = if (bearerVisible) R.string.credential_hide else R.string.credential_show,
                        ),
                    )
                }
            },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
        )
        if (hasExistingBearer) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.mcp_error_empty_bearer_replacement),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        onBearerChange("")
                        McpSettingsUiIntent.KeepExistingBearer.emit()
                    },
                    enabled = !busy,
                ) {
                    Text(text = stringResource(R.string.credential_undo_change))
                }
            }
        }
    }
}

/**
 * 可折叠结构化自定义请求头编辑器，避免要求用户手写 JSON。
 *
 * @param existingHeaderNames 本机已有的请求头名称，不包含值。
 * @param headersMode 保存时对原请求头的处置方式。
 * @param expanded 当前内容是否展开。
 * @param busy 是否正在处理后台操作。
 * @param headerRows 本次替换时临时编辑的请求头行。
 * @param onToggleExpanded 展开或收起请求头编辑区的回调。
 * @param onHeaderRowsChange 同步临时请求头草稿的回调。
 * @param emit 将用户操作交回页面处理的回调。
 */
@Composable
private fun CustomHeadersSection(
    existingHeaderNames: List<String>,
    headersMode: McpSecretEditMode,
    expanded: Boolean,
    busy: Boolean,
    headerRows: List<Pair<String, String>>,
    onToggleExpanded: () -> Unit,
    onHeaderRowsChange: (List<Pair<String, String>>) -> Unit,
    emit: McpSettingsUiIntent.() -> Unit,
) {
    // 收起高级选项只影响可见性，请求头的保留方式由编辑状态决定。
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggleExpanded)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.mcp_custom_headers_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (existingHeaderNames.isNotEmpty() && headersMode != McpSecretEditMode.Replace) {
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
                                text = if (headersMode == McpSecretEditMode.Clear) {
                                    stringResource(R.string.mcp_custom_headers_cleared_hint)
                                } else {
                                    stringResource(
                                        id = R.string.mcp_custom_headers_saved_summary,
                                        formatArgs = arrayOf<Any>(
                                            existingHeaderNames.size,
                                            existingHeaderNames.joinToString(", ")
                                        ),
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PageOutlinedButton(
                                    onClick = {
                                        if (headerRows.isEmpty()) {
                                            onHeaderRowsChange(listOf("" to ""))
                                        }
                                        McpSettingsUiIntent.StartReplaceHeaders.emit()
                                    },
                                    enabled = !busy,
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text(text = stringResource(R.string.mcp_custom_headers_replace))
                                }
                                if (headersMode == McpSecretEditMode.KeepExisting) {
                                    TextButton(
                                        onClick = { McpSettingsUiIntent.ClearHeaders.emit() },
                                        enabled = !busy,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.credential_clear),
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                } else {
                                    TextButton(
                                        onClick = { McpSettingsUiIntent.KeepExistingHeaders.emit() },
                                        enabled = !busy,
                                    ) {
                                        Text(text = stringResource(R.string.credential_undo_change))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    headerRows.forEachIndexed { index, (key, value) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            PageOutlinedTextField(
                                value = key,
                                onValueChange = { nextKey ->
                                    onHeaderRowsChange(
                                        headerRows.toMutableList().apply {
                                            this[index] = nextKey to value
                                        }
                                    )
                                },
                                label = { Text(stringResource(R.string.tool_settings_key_label)) },
                                singleLine = true,
                                enabled = !busy,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            )
                            PageOutlinedTextField(
                                value = value,
                                onValueChange = { nextValue ->
                                    onHeaderRowsChange(
                                        headerRows.toMutableList().apply {
                                            this[index] = key to nextValue
                                        }
                                    )
                                },
                                label = { Text(stringResource(R.string.tool_settings_value_label)) },
                                singleLine = true,
                                enabled = !busy,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    onHeaderRowsChange(
                                        headerRows.toMutableList().apply { removeAt(index) }
                                    )
                                },
                                enabled = !busy,
                                modifier = Modifier.size(34.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.delete),
                                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.80f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            onClick = { onHeaderRowsChange(headerRows + ("" to "")) },
                            enabled = !busy,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = stringResource(R.string.tool_settings_add_entry))
                        }
                        if (existingHeaderNames.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    onHeaderRowsChange(emptyList())
                                    McpSettingsUiIntent.KeepExistingHeaders.emit()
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
    }
}
