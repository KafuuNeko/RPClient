@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package me.kafuuneko.rpclient.feature.toolsettings.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HttpBindingDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.KeyValueDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolCodeEditorTarget
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolConnectionListItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsDialogState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsEditorMode
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.libs.agent.connection.ResponseFormat
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolKind
import me.kafuuneko.rpclient.libs.agent.connection.ToolBindingTarget
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpMethod
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import me.kafuuneko.rpclient.ui.dialog.AppCodeEditorDialog
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpSegmentedTabs
import me.kafuuneko.rpclient.ui.widgets.draggableScrollIndicator

/** HTTP 工具编辑器的三阶段分组页签：基础身份与连接、请求构造、响应解析。 */
private enum class HttpToolEditorTab(@param:StringRes val labelRes: Int) {
    Basic(R.string.tool_settings_tab_basic),
    Request(R.string.tool_settings_tab_request),
    Response(R.string.tool_settings_tab_response),
}

/**
 * 渲染 HTTP 或网页读取工具的结构化编辑弹窗，复杂 JSON 由独立子编辑器承接。
 *
 * @param dialog 当前工具表单草稿状态。
 * @param connections 可供绑定的连接摘要列表。
 * @param busy 是否正在执行保存等异步操作。
 * @param emit 将用户交互派发至 ViewModel。
 */
@Composable
internal fun ToolEditorDialog(
    dialog: ToolSettingsDialogState.ToolEditor,
    connections: List<ToolConnectionListItem>,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    ToolEditorDialogScaffold(
        dialog = dialog,
        connections = connections,
        busy = busy,
        initialTab = HttpToolEditorTab.Basic,
        emit = emit,
    )
}

/** 独立全高 JSON 代码编辑弹窗，用于编辑参数 Schema 或静态请求体模板。 */
@Composable
internal fun ToolJsonSubEditorDialog(
    target: ToolCodeEditorTarget,
    initialValue: String,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 随编辑目标重建文本缓冲，确认后通过意图回写父表单草稿。
    val state = remember(key1 = target, key2 = initialValue) { TextFieldState(initialValue) }
    val titleRes = if (target == ToolCodeEditorTarget.Parameters) {
        R.string.tool_settings_schema
    } else {
        R.string.tool_settings_request_body
    }
    AppCodeEditorDialog(
        onDismissRequest = { ToolSettingsUiIntent.DismissCodeEditor.emit() },
        title = stringResource(titleRes),
        state = state,
        editorHeight = 280.dp,
        onConfirm = {
            ToolSettingsUiIntent.ApplyCodeEditor(
                target = target,
                value = state.text.toString(),
            ).emit()
        },
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .widthIn(max = 540.dp),
    )
}

/** 工具编辑弹窗外壳，组装头部摘要、固定操作栏与可切换页签的主体表单。 */
@Composable
private fun ToolEditorDialogScaffold(
    dialog: ToolSettingsDialogState.ToolEditor,
    connections: List<ToolConnectionListItem>,
    busy: Boolean,
    initialTab: HttpToolEditorTab,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    val isReader = dialog.kind == HttpToolKind.ReadUrl
    val selectedConnection = connections.firstOrNull { it.id == dialog.connectionId }
    val titleRes = when (dialog.mode) {
        ToolSettingsEditorMode.Create -> R.string.tool_settings_create_tool_title
        ToolSettingsEditorMode.Edit -> R.string.tool_settings_edit_tool_title
        ToolSettingsEditorMode.Copy -> R.string.tool_settings_copy_tool_title
    }
    val subtitle = when {
        isReader -> stringResource(R.string.tool_settings_kind_read_url)
        selectedConnection != null -> "${selectedConnection.method} · ${selectedConnection.name}"
        else -> stringResource(R.string.tool_settings_unbound)
    }
    // 仅在组合层维护当前页签与高级区展开状态，业务草稿始终由 ViewModel 持有。
    var activeTab by rememberSaveable(dialog.id) { mutableStateOf(initialTab) }
    var showAdvancedMapping by rememberSaveable(dialog.id) {
        mutableStateOf(
            value = dialog.errorPath.isNotBlank() || dialog.nextCursorPath.isNotBlank(),
        )
    }

    // 取消脚手架内置 380dp 高度上限，使页签栏与校验提示固定而中间表单自由滚动。
    AppDialogScaffold(
        onDismissRequest = { ToolSettingsUiIntent.DismissDialog.emit() },
        title = stringResource(titleRes),
        subtitle = subtitle,
        subtitleMaxLines = 1,
        badgeIcon = if (isReader) Icons.Rounded.Language else Icons.Rounded.Build,
        compactHeader = true,
        scrollableContent = false,
        windowInset = 12.dp,
        confirmText = stringResource(R.string.save),
        dismissText = stringResource(R.string.cancel),
        confirmEnabled = !busy,
        isConfirmLoading = busy,
        onConfirm = { ToolSettingsUiIntent.SaveDialog.emit() },
        onDismiss = { ToolSettingsUiIntent.DismissDialog.emit() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 4.dp)
            .widthIn(max = 520.dp),
    ) {
        ToolEditorDialogBody(
            dialog = dialog,
            isReader = isReader,
            connections = connections,
            selectedMethod = selectedConnection?.method,
            activeTab = activeTab,
            onSelectTab = { tab -> activeTab = tab },
            showAdvancedMapping = showAdvancedMapping,
            onToggleAdvancedMapping = { showAdvancedMapping = !showAdvancedMapping },
            busy = busy,
            emit = emit,
        )
    }
}

/** 工具编辑弹窗内容区：顶部分段页签、独立滚动表单视口与底部固定错误提示条。 */
@Composable
private fun ToolEditorDialogBody(
    dialog: ToolSettingsDialogState.ToolEditor,
    isReader: Boolean,
    connections: List<ToolConnectionListItem>,
    selectedMethod: String?,
    activeTab: HttpToolEditorTab,
    onSelectTab: (HttpToolEditorTab) -> Unit,
    showAdvancedMapping: Boolean,
    onToggleAdvancedMapping: () -> Unit,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(activeTab) { scrollState.scrollTo(0) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 仅 HTTP 接口工具按基础、请求、响应分段，网页读取工具直接展示精简表单。
        if (!isReader) {
            RpSegmentedTabs(
                tabs = HttpToolEditorTab.entries,
                selectedTab = activeTab,
                onTabSelected = onSelectTab,
                tabLabel = { tab -> stringResource(tab.labelRes) },
            )
        }
        Column(
            modifier = Modifier
                .weight(weight = 1f, fill = false)
                .fillMaxWidth()
                .draggableScrollIndicator(scrollState)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (isReader) {
                HttpToolIdentityCard(dialog = dialog, busy = busy, emit = emit)
                SchemaPreviewCard(dialog = dialog, busy = busy, emit = emit)
            } else {
                HttpToolTabContent(
                    activeTab = activeTab,
                    dialog = dialog,
                    connections = connections,
                    selectedMethod = selectedMethod,
                    showAdvancedMapping = showAdvancedMapping,
                    onToggleAdvancedMapping = onToggleAdvancedMapping,
                    busy = busy,
                    emit = emit,
                )
            }
        }
        // 校验错误固定在底部操作区上方，避免切页或滚动后遗漏错误提示。
        dialog.errorRes?.let { resId ->
            ErrorMessageBanner(resId = resId)
        }
    }
}

/** 按当前激活页签分发 HTTP 工具的表单分区。 */
@Composable
private fun HttpToolTabContent(
    activeTab: HttpToolEditorTab,
    dialog: ToolSettingsDialogState.ToolEditor,
    connections: List<ToolConnectionListItem>,
    selectedMethod: String?,
    showAdvancedMapping: Boolean,
    onToggleAdvancedMapping: () -> Unit,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 切换页签仅改变展示分区，所有草稿变更仍实时写入同一 ToolEditor 状态。
    when (activeTab) {
        HttpToolEditorTab.Basic -> HttpToolBasicTab(
            dialog = dialog,
            connections = connections,
            method = selectedMethod,
            busy = busy,
            emit = emit,
        )

        HttpToolEditorTab.Request -> HttpToolRequestTab(
            dialog = dialog,
            busy = busy,
            emit = emit,
        )

        HttpToolEditorTab.Response -> HttpToolResponseTab(
            dialog = dialog,
            showAdvancedMapping = showAdvancedMapping,
            onToggleAdvancedMapping = onToggleAdvancedMapping,
            busy = busy,
            emit = emit,
        )
    }
}

/** 基础页签：配置工具标识、绑定连接及依赖连接 HTTP 方法的网页搜索模式。 */
@Composable
private fun HttpToolBasicTab(
    dialog: ToolSettingsDialogState.ToolEditor,
    connections: List<ToolConnectionListItem>,
    method: String?,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    HttpToolIdentityCard(dialog = dialog, busy = busy, emit = emit)
    HttpToolConnectionCard(
        dialog = dialog,
        connections = connections,
        method = method,
        busy = busy,
        emit = emit,
    )
}

/** 请求页签：按模型入参 Schema、参数绑定与静态请求体的自然顺序组织配置。 */
@Composable
private fun HttpToolRequestTab(
    dialog: ToolSettingsDialogState.ToolEditor,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 按输入参数到请求正文的顺序展示，方便核对绑定的来源。
    SchemaPreviewCard(dialog = dialog, busy = busy, emit = emit)
    BindingsSection(
        bindings = dialog.bindings,
        enabled = !busy,
        emit = emit,
    )
    RequestBodyPreviewCard(
        bodyJson = dialog.bodyJson,
        busy = busy,
        emit = emit,
    )
}

/** 响应页签：集中配置响应列表路径、HTML 解析器、提取字段以及错误与分页指针。 */
@Composable
private fun HttpToolResponseTab(
    dialog: ToolSettingsDialogState.ToolEditor,
    showAdvancedMapping: Boolean,
    onToggleAdvancedMapping: () -> Unit,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 试运行显式打开确认弹窗，编辑和切换格式都不会发起请求。
    ResponseParsingCard(dialog = dialog, busy = busy, emit = emit)
    PageOutlinedButton(
        onClick = { ToolSettingsUiIntent.PreviewTool.emit() },
        enabled = !busy,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(
            imageVector = Icons.Rounded.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = stringResource(R.string.tool_settings_preview))
    }
    if (dialog.format == ResponseFormat.Html) {
        HtmlRulesEditor(draft = dialog.html, enabled = !busy, emit = emit)
        return
    }
    FieldMappingsSection(
        fields = dialog.fields,
        enabled = !busy,
        emit = emit,
    )
    AdvancedResponseCard(
        dialog = dialog,
        expanded = showAdvancedMapping,
        onToggle = onToggleAdvancedMapping,
        busy = busy,
        emit = emit,
    )
}

/** 工具函数名与模型说明分组卡片。 */
@Composable
private fun HttpToolIdentityCard(
    dialog: ToolSettingsDialogState.ToolEditor,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 函数名采用等宽字体便于检查标识符规范，说明保持多行可编辑。
    EditorSectionCard {
        PageOutlinedTextField(
            value = dialog.name,
            onValueChange = { value -> ToolSettingsUiIntent.ChangeToolName(value).emit() },
            label = { Text(stringResource(R.string.tool_settings_function_name_label)) },
            placeholder = { Text("web_search") },
            textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
            singleLine = true,
            enabled = !busy,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        PageOutlinedTextField(
            value = dialog.description,
            onValueChange = { value -> ToolSettingsUiIntent.ChangeToolDescription(value).emit() },
            label = { Text(stringResource(R.string.tool_settings_description)) },
            minLines = 2,
            maxLines = 4,
            enabled = !busy,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 连接绑定与网页搜索来源分组卡片，使方法变更对自动搜索可用性的影响直观可见。 */
@Composable
private fun HttpToolConnectionCard(
    dialog: ToolSettingsDialogState.ToolEditor,
    connections: List<ToolConnectionListItem>,
    method: String?,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 换绑连接后禁用自动搜索选项，防止未重新确认的外部服务静默接收自动查询。
    val rebound =
        dialog.mode == ToolSettingsEditorMode.Edit && dialog.connectionId != dialog.originalConnectionId
    val searchOptions = SearchMode.entries.map { mode ->
        val labelRes = when (mode) {
            SearchMode.None -> R.string.none
            SearchMode.Manual -> R.string.manual
            SearchMode.Automatic -> R.string.auto
        }
        val supported = when (mode) {
            SearchMode.None -> true
            SearchMode.Manual ->
                method == null || method == ToolHttpMethod.Get || method == ToolHttpMethod.Post

            SearchMode.Automatic -> method == ToolHttpMethod.Get && !rebound
        }
        CompactSegmentedOption(
            value = mode,
            label = stringResource(labelRes),
            enabled = supported,
        )
    }

    // 上半区选择目标连接，下半区通过分段条切换搜索来源模式。
    EditorSectionCard {
        ConnectionDropdownField(
            connections = connections,
            selectedId = dialog.connectionId,
            enabled = !busy,
            onSelect = { id -> ToolSettingsUiIntent.SelectToolConnection(id).emit() },
        )
        if (connections.isEmpty()) {
            Text(
                text = stringResource(R.string.tool_settings_no_connection_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DialogFieldLabel(text = stringResource(R.string.tool_settings_search_mode))
            CompactSegmentedSelector(
                options = searchOptions,
                selected = dialog.searchMode,
                enabled = !busy,
                onSelect = { mode -> ToolSettingsUiIntent.SelectSearchMode(mode).emit() },
            )
        }
    }
}

/** 参数 Schema 摘要卡片，点击进入全高 JSON 代码编辑弹窗。 */
@Composable
private fun SchemaPreviewCard(
    dialog: ToolSettingsDialogState.ToolEditor,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    JsonPreviewActionCard(
        title = stringResource(R.string.tool_settings_schema),
        chips = dialog.parameterSummary,
        emptyLabel = stringResource(R.string.tool_settings_schema_empty),
        enabled = !busy,
        onEditClick = {
            ToolSettingsUiIntent.OpenCodeEditor(ToolCodeEditorTarget.Parameters).emit()
        },
    )
}

/** 静态 JSON 请求体摘要卡片，归属请求页签以便与参数绑定一并检查。 */
@Composable
private fun RequestBodyPreviewCard(
    bodyJson: String,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    val preview = bodyJson.lineSequence().firstOrNull().orEmpty().ifBlank { "{}" }
    JsonPreviewActionCard(
        title = stringResource(R.string.tool_settings_request_body),
        chips = emptyList(),
        emptyLabel = preview,
        enabled = !busy,
        onEditClick = {
            ToolSettingsUiIntent.OpenCodeEditor(ToolCodeEditorTarget.RequestBody).emit()
        },
    )
}

/** 将响应格式与服务提供方分离，仅结构化响应显示列表指针。 */
@Composable
private fun ResponseParsingCard(
    dialog: ToolSettingsDialogState.ToolEditor,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    EditorSectionCard {
        DialogFieldLabel(text = stringResource(R.string.tool_settings_format))
        CompactSegmentedSelector(
            options = ResponseFormat.entries.map {
                CompactSegmentedOption(
                    it,
                    if (it == ResponseFormat.Auto) stringResource(R.string.auto) else it.name.uppercase()
                )
            },
            selected = dialog.format,
            enabled = !busy,
            compact = true,
            onSelect = { ToolSettingsUiIntent.SelectResponseFormat(it).emit() },
        )
        // HTML 的字段相对于结果节点提取，不再经过第二套 JSON 指针。
        if (dialog.format != ResponseFormat.Html) {
            PageOutlinedTextField(
                value = dialog.responsePath,
                onValueChange = { value ->
                    ToolSettingsUiIntent.ChangeToolResponsePath(value).emit()
                },
                label = { Text(text = stringResource(R.string.tool_settings_response_path)) },
                placeholder = { Text(text = "/results") },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                singleLine = true,
                enabled = !busy,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 可折叠高级响应映射卡片，仅承载错误路径与下一页游标路径。 */
@Composable
private fun AdvancedResponseCard(
    dialog: ToolSettingsDialogState.ToolEditor,
    expanded: Boolean,
    onToggle: () -> Unit,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 折叠收纳低频错误与游标指针，展开时展示等宽路径输入框。
    EditorSectionCard {
        CollapsibleSectionHeader(
            title = stringResource(R.string.tool_settings_advanced_mapping),
            expanded = expanded,
            onToggle = onToggle,
        )
        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PageOutlinedTextField(
                    value = dialog.errorPath,
                    onValueChange = { value ->
                        ToolSettingsUiIntent.ChangeToolErrorPath(value).emit()
                    },
                    label = { Text(stringResource(R.string.tool_settings_error_path)) },
                    placeholder = { Text("/error") },
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                    singleLine = true,
                    enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                PageOutlinedTextField(
                    value = dialog.nextCursorPath,
                    onValueChange = { value ->
                        ToolSettingsUiIntent.ChangeToolNextCursorPath(value).emit()
                    },
                    label = { Text(stringResource(R.string.tool_settings_next_cursor_path)) },
                    placeholder = { Text("/next_cursor") },
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                    singleLine = true,
                    enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private fun previewSampleConnections(): List<ToolConnectionListItem> = listOf(
    ToolConnectionListItem(
        id = "ddg",
        name = "Example",
        url = "https://example.org/search",
        method = ToolHttpMethod.Get,
    ),
)

private fun previewSampleHttpTool(): ToolSettingsDialogState.ToolEditor =
    ToolSettingsDialogState.ToolEditor(
        // 使用固定的搜索参数示例展示模型入参与查询串的映射。
        id = "ddg-tool",
        mode = ToolSettingsEditorMode.Edit,
        kind = HttpToolKind.Http,
        name = "example_search",
        description = "Search the public web with Example for page titles, links, and snippets.",
        connectionId = "ddg",
        parameterSummary = listOf("query* (string)"),
        searchMode = SearchMode.Automatic,
        format = ResponseFormat.Json,
        responsePath = "/items",
        bindings = listOf(
            HttpBindingDraft(
                argument = "/query",
                target = ToolBindingTarget.Query,
                path = "q",
            ),
        ),
        fields = listOf(
            KeyValueDraft(key = "title", value = "/title"),
            KeyValueDraft(key = "url", value = "/link"),
            KeyValueDraft(key = "summary", value = "/description"),
        ),
    )

@Preview(
    name = "HTTP Tool Editor - Basic Dark",
    showBackground = true,
    widthDp = 390,
    heightDp = 760,
)
@Composable
private fun HttpToolEditorBasicDarkPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        Box(modifier = Modifier.fillMaxSize()) {
            ToolEditorDialogScaffold(
                dialog = previewSampleHttpTool(),
                connections = previewSampleConnections(),
                busy = false,
                initialTab = HttpToolEditorTab.Basic,
                emit = {},
            )
        }
    }
}

@Preview(
    name = "HTTP Tool Editor - Request Dark",
    showBackground = true,
    widthDp = 390,
    heightDp = 760,
)
@Composable
private fun HttpToolEditorRequestDarkPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        Box(modifier = Modifier.fillMaxSize()) {
            ToolEditorDialogScaffold(
                dialog = previewSampleHttpTool(),
                connections = previewSampleConnections(),
                busy = false,
                initialTab = HttpToolEditorTab.Request,
                emit = {},
            )
        }
    }
}

@Preview(
    name = "HTTP Tool Editor - Response Dark",
    showBackground = true,
    widthDp = 390,
    heightDp = 760,
)
@Composable
private fun HttpToolEditorResponseDarkPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        Box(modifier = Modifier.fillMaxSize()) {
            ToolEditorDialogScaffold(
                dialog = previewSampleHttpTool(),
                connections = previewSampleConnections(),
                busy = false,
                initialTab = HttpToolEditorTab.Response,
                emit = {},
            )
        }
    }
}

@Preview(
    name = "HTTP Tool Editor - Response Light",
    showBackground = true,
    widthDp = 390,
    heightDp = 760,
)
@Composable
private fun HttpToolEditorResponseLightPreview() {
    AppTheme(darkTheme = false, dynamicColor = false) {
        Box(modifier = Modifier.fillMaxSize()) {
            ToolEditorDialogScaffold(
                dialog = previewSampleHttpTool(),
                connections = previewSampleConnections(),
                busy = false,
                initialTab = HttpToolEditorTab.Response,
                emit = {},
            )
        }
    }
}

@Preview(name = "URL Reader Editor - Light", showBackground = true, widthDp = 390, heightDp = 640)
@Composable
private fun UrlReaderEditorLightPreview() {
    // 以只读链接工具检查浅色主题下的参数摘要。
    AppTheme(darkTheme = false, dynamicColor = false) {
        Box(modifier = Modifier.fillMaxSize()) {
            ToolEditorDialogScaffold(
                dialog = ToolSettingsDialogState.ToolEditor(
                    id = "reader",
                    mode = ToolSettingsEditorMode.Edit,
                    kind = HttpToolKind.ReadUrl,
                    name = "read_url",
                    description = "Read public web pages with optional CSS selectors.",
                    parameterSummary = listOf("url* (string)", "select (string)", "find (string)"),
                ),
                connections = emptyList(),
                busy = false,
                initialTab = HttpToolEditorTab.Basic,
                emit = {},
            )
        }
    }
}
