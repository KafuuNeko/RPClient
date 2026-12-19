@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package me.kafuuneko.rpclient.feature.toolsettings.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HttpBindingDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.KeyValueDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolConnectionListItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.libs.agent.connection.ToolBindingTarget
import me.kafuuneko.rpclient.ui.theme.LocalDialogControlOpacity
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpMetaPill
import me.kafuuneko.rpclient.ui.widgets.pageFilterChipColors

/** 分段单选器的单个候选项配置。 */
internal data class CompactSegmentedOption<T>(
    val value: T,
    val label: String,
    val enabled: Boolean = true,
)

/**
 * 弹窗内圆角分组卡片容器，按语义聚合关联表单项并遵循弹窗控件透明度。
 *
 * @param modifier 外层容器修饰符。
 * @param content 分组内部垂直排列的表单项。
 */
@Composable
internal fun EditorSectionCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    // 复用柔和低饱和底板与微边框，在高透明弹窗外观下自动交由 AppSurface 适配。
    AppSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f),
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/**
 * 弹窗内紧凑分段单选条，用于网页搜索来源、HTML 解析器与参数绑定目标切换。
 *
 * @param options 按顺序展示的候选项集合。
 * @param selected 当前选中的值。
 * @param enabled 整组控件是否可交互。
 * @param compact 是否采用更紧凑的内边距以适配嵌套卡片头部。
 * @param onSelect 用户切换选项后的回调。
 * @param modifier 外层容器修饰符。
 */
@Composable
internal fun <T> CompactSegmentedSelector(
    options: List<CompactSegmentedOption<T>>,
    selected: T,
    enabled: Boolean,
    compact: Boolean = false,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val controlOpacity = LocalDialogControlOpacity.current ?: 1f
    val borderOpacity = controlOpacity.coerceAtLeast(0.25f)
    // 外层圆角轨道承载互斥选项，等分槽位并挂载单选分组无障碍语义。
    AppSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(if (compact) 10.dp else 12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { option ->
                val isSelected = option.value == selected
                CompactSegmentedItem(
                    label = option.label,
                    isSelected = isSelected,
                    enabled = enabled && option.enabled,
                    compact = compact,
                    borderOpacity = borderOpacity,
                    onClick = {
                        if (!isSelected) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(option.value)
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 分段单选条的单个选项胶囊，独立处理选中态抬升、禁用降噪与单行省略。 */
@Composable
private fun CompactSegmentedItem(
    label: String,
    isSelected: Boolean,
    enabled: Boolean,
    compact: Boolean,
    borderOpacity: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f)
        isSelected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    // 选中态抬高卡片表面并附加主色微描边，未选中态贴合外层轨道底色。
    AppSurface(
        modifier = modifier.semantics {
            selected = isSelected
            role = Role.Tab
        },
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(if (compact) 8.dp else 9.dp),
        color = if (isSelected) MaterialTheme.colorScheme.surface else Color.Transparent,
        border = if (isSelected) {
            BorderStroke(
                width = 0.8.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.42f * borderOpacity),
            )
        } else {
            null
        },
        shadowElevation = if (isSelected) 1.dp else 0.dp,
    ) {
        Text(
            text = label,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = 8.dp,
                    vertical = if (compact) 6.dp else 8.dp,
                ),
            textAlign = TextAlign.Center,
            style = if (compact) {
                MaterialTheme.typography.labelSmall
            } else {
                MaterialTheme.typography.labelMedium
            },
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 渲染连接绑定下拉选择器，同时标注已停用或待配置连接的辅助状态。 */
@Composable
internal fun ConnectionDropdownField(
    connections: List<ToolConnectionListItem>,
    selectedId: String?,
    enabled: Boolean,
    onSelect: (String?) -> Unit,
) {
    // 仅维护下拉菜单展开瞬态，选中结果通过回调交给表单状态。
    var expanded by remember { mutableStateOf(false) }
    val selectedConnection = connections.firstOrNull { it.id == selectedId }
    val displayText = selectedConnection?.let { "${it.name} (${it.method})" }
        ?: stringResource(R.string.none)
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (enabled) expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        PageOutlinedTextField(
            value = displayText,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            enabled = enabled,
            label = { Text(stringResource(R.string.tool_settings_bind_connection)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = enabled),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.none)) },
                onClick = {
                    expanded = false
                    onSelect(null)
                },
            )
            connections.forEach { connection ->
                val statusSuffix = when {
                    !connection.enabled -> " · ${stringResource(R.string.disabled)}"
                    connection.needsConfiguration ->
                        " · ${stringResource(R.string.tool_settings_needs_configuration)}"

                    else -> ""
                }
                DropdownMenuItem(
                    text = { Text("${connection.name} (${connection.method})$statusSuffix") },
                    onClick = {
                        expanded = false
                        onSelect(connection.id)
                    },
                )
            }
        }
    }
}

/** 展示 JSON 配置项的紧凑摘要与独立代码编辑器跳转入口。 */
@Composable
internal fun JsonPreviewActionCard(
    title: String,
    chips: List<String>,
    emptyLabel: String,
    enabled: Boolean,
    onEditClick: () -> Unit,
) {
    // 统一复用分组卡片外框；有参数摘要时展示胶囊，否则显示紧凑等宽代码预览。
    EditorSectionCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            DialogFieldLabel(
                text = title,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onEditClick,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Code,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.tool_settings_edit_json),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        if (chips.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                chips.forEach { chip -> RpMetaPill(text = chip) }
            }
        } else {
            Text(
                text = emptyLabel,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 渲染工具参数到 Query 或 JSON 请求体的动态绑定列表区域。 */
@Composable
internal fun BindingsSection(
    bindings: List<HttpBindingDraft>,
    enabled: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 分组卡内顶部展示标题、计数与新增操作，每条绑定以独立嵌套子卡呈现映射方向。
    EditorSectionCard {
        SectionHeaderWithAddAction(
            title = stringResource(R.string.tool_settings_bindings_title),
            count = bindings.size,
            enabled = enabled,
            onAdd = { ToolSettingsUiIntent.AddToolBinding.emit() },
        )
        if (bindings.isNotEmpty()) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                bindings.forEachIndexed { index, binding ->
                    BindingItemCard(
                        index = index,
                        binding = binding,
                        enabled = enabled,
                        emit = emit,
                    )
                }
            }
        }
    }
}

/**
 * 渲染 HTTP 响应字段提取映射区，使用单次列标题与紧凑等宽输入框避免窄屏标签折行。
 *
 * @param fields 当前响应字段投影草稿列表。
 * @param enabled 控件是否允许编辑。
 * @param emit 用户交互意图回调。
 */
@Composable
internal fun FieldMappingsSection(
    fields: List<KeyValueDraft>,
    enabled: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 顶部集中提供新增入口；常规宽度展示单次列头与对齐映射行，超窄屏退化为纵向子卡。
    EditorSectionCard {
        SectionHeaderWithAddAction(
            title = stringResource(R.string.tool_settings_fields_title),
            count = fields.size,
            enabled = enabled,
            onAdd = { ToolSettingsUiIntent.AddToolField.emit() },
        )
        if (fields.isNotEmpty()) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
            )
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                if (maxWidth >= 220.dp) {
                    FieldMappingColumnLayout(
                        fields = fields,
                        enabled = enabled,
                        emit = emit,
                    )
                } else {
                    FieldMappingStackedLayout(
                        fields = fields,
                        enabled = enabled,
                        emit = emit,
                    )
                }
            }
        }
    }
}

/** 渲染通用的动态键值对编辑区，复用于连接编辑器静态 Query 与请求头配置。 */
@Composable
internal fun KeyValueListSection(
    title: String,
    rows: List<KeyValueDraft>,
    keyLabel: String,
    valueLabel: String,
    enabled: Boolean,
    onAdd: () -> Unit,
    onUpdate: (Int, String, String) -> Unit,
    onRemove: (Int) -> Unit,
) {
    // 每行保持键、值并排与删除按钮，空白行的裁剪与校验由保存阶段统一处理。
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            DialogFieldLabel(text = title)
            TextButton(
                onClick = onAdd,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.tool_settings_add_entry),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        rows.forEachIndexed { index, row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PageOutlinedTextField(
                    value = row.key,
                    onValueChange = { value -> onUpdate(index, value, row.value) },
                    label = { Text(keyLabel) },
                    singleLine = true,
                    enabled = enabled,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                )
                PageOutlinedTextField(
                    value = row.value,
                    onValueChange = { value -> onUpdate(index, row.key, value) },
                    label = { Text(valueLabel) },
                    singleLine = true,
                    enabled = enabled,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { onRemove(index) },
                    enabled = enabled,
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
    }
}

/** 渲染可点击展开/收起的高级配置区标题栏。 */
@Composable
internal fun CollapsibleSectionHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    // 点击整行切换展开态，右侧图标同步指示折叠方向。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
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
}

/** 渲染单行枚举选项胶囊，用于连接编辑器的 HTTP 方法及认证方式选择。 */
@Composable
internal fun OptionChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // 禁用文字换行以保持流式胶囊行高整齐。
    PageFilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        },
        colors = pageFilterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    )
}

/** 弹窗表单分段小标题。 */
@Composable
internal fun DialogFieldLabel(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 弹窗内就地展示本地化校验错误文案。 */
@Composable
internal fun ErrorMessageText(resId: Int) {
    Text(
        text = stringResource(resId),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}

/** 弹窗底部固定错误提示条，避免切换页签或滚动表单时遗漏校验反馈。 */
@Composable
internal fun ErrorMessageBanner(resId: Int) {
    val errorColor = MaterialTheme.colorScheme.error
    // 使用柔和警示底色与图标强调错误信息，保持单行或紧凑多行展示。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = errorColor.copy(alpha = 0.12f),
        border = BorderStroke(
            width = 0.6.dp,
            color = errorColor.copy(alpha = 0.35f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = errorColor,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(resId),
                style = MaterialTheme.typography.bodySmall,
                color = errorColor,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 统一的分段标题、条目计数与新增操作行。 */
@Composable
private fun SectionHeaderWithAddAction(
    title: String,
    count: Int,
    enabled: Boolean,
    onAdd: () -> Unit,
) {
    // 左侧展示标题与非零计数胶囊，右侧放置紧凑新增按钮。
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DialogFieldLabel(text = title)
            if (count > 0) {
                RpMetaPill(text = count.toString())
            }
        }
        TextButton(
            onClick = onAdd,
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.tool_settings_add_entry),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

/** 单条参数绑定嵌套子卡：顶部切换 Query/Body 目标，底部以箭头关联参数与目标路径。 */
@Composable
private fun BindingItemCard(
    index: Int,
    binding: HttpBindingDraft,
    enabled: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 嵌套浅色子卡区分相邻绑定条目，先选目标位置再填写源参数与目标路径。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BindingTargetFields(
                index = index,
                binding = binding,
                enabled = enabled,
                emit = emit,
            )
            BindingPathFields(
                index = index,
                binding = binding,
                enabled = enabled,
                emit = emit,
            )
        }
    }
}

/** 映射目标只能在 Query 与 Body 间切换，控件不解释目标地址。 */
@Composable
private fun BindingTargetFields(
    index: Int,
    binding: HttpBindingDraft,
    enabled: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    val options = listOf(
        CompactSegmentedOption(
            value = ToolBindingTarget.Query,
            label = stringResource(R.string.tool_settings_target_query),
        ),
        CompactSegmentedOption(
            value = ToolBindingTarget.Body,
            label = stringResource(R.string.tool_settings_target_body),
        ),
    )
    // 左侧紧凑分段条切换 Query/Body 目标，右侧对齐放置删除图标按钮。
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CompactSegmentedSelector(
            options = options,
            selected = binding.target,
            enabled = enabled,
            compact = true,
            onSelect = { target ->
                ToolSettingsUiIntent.UpdateToolBinding(
                    index = index,
                    argument = binding.argument,
                    target = target,
                    path = binding.path,
                ).emit()
            },
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = { ToolSettingsUiIntent.RemoveToolBinding(index).emit() },
            enabled = enabled,
            modifier = Modifier.size(30.dp),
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

/** 参数与目标路径保持独立字段，窄屏下自动切换为纵向排布防止截断。 */
@Composable
private fun BindingPathFields(
    index: Int,
    binding: HttpBindingDraft,
    enabled: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    val argumentLabel = stringResource(R.string.tool_settings_binding_argument)
    val isBody = binding.target == ToolBindingTarget.Body
    val targetLabel = stringResource(
        id = if (isBody) {
            R.string.tool_settings_binding_path_body
        } else {
            R.string.tool_settings_binding_path_query
        },
    )
    val targetPlaceholder = if (isBody) "/q" else "q"
    val onArgumentChange: (String) -> Unit = { value ->
        ToolSettingsUiIntent.UpdateToolBinding(
            index = index,
            argument = value,
            target = binding.target,
            path = binding.path,
        ).emit()
    }
    val onPathChange: (String) -> Unit = { value ->
        ToolSettingsUiIntent.UpdateToolBinding(
            index = index,
            argument = binding.argument,
            target = binding.target,
            path = value,
        ).emit()
    }
    // 按可用宽度在左右方向映射与纵向堆叠之间自适应切换。
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (maxWidth >= 210.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CompactLabeledCodeField(
                    label = argumentLabel,
                    value = binding.argument,
                    placeholder = "/query",
                    enabled = enabled,
                    onValueChange = onArgumentChange,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier
                        .padding(bottom = 11.dp)
                        .size(15.dp),
                )
                CompactLabeledCodeField(
                    label = targetLabel,
                    value = binding.path,
                    placeholder = targetPlaceholder,
                    enabled = enabled,
                    onValueChange = onPathChange,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CompactLabeledCodeField(
                    label = argumentLabel,
                    value = binding.argument,
                    placeholder = "/query",
                    enabled = enabled,
                    onValueChange = onArgumentChange,
                )
                CompactLabeledCodeField(
                    label = targetLabel,
                    value = binding.path,
                    placeholder = targetPlaceholder,
                    enabled = enabled,
                    onValueChange = onPathChange,
                )
            }
        }
    }
}

/** 常规宽度下的字段提取表格排布：单次列头搭配 4:6 比例的输出字段与来源路径行。 */
@Composable
private fun FieldMappingColumnLayout(
    fields: List<KeyValueDraft>,
    enabled: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 来源 JSON Pointer 通常比输出字段名更长，按 0.40/0.60 分配宽度减少内容截断。
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.tool_settings_field_name),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(0.40f),
            )
            Spacer(modifier = Modifier.width(14.dp))
            Text(
                text = stringResource(R.string.tool_settings_field_pointer),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(0.60f),
            )
            Spacer(modifier = Modifier.width(30.dp))
        }
        fields.forEachIndexed { index, row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CompactCodeTextField(
                    value = row.key,
                    onValueChange = { value ->
                        ToolSettingsUiIntent.UpdateToolField(
                            index = index,
                            key = value,
                            value = row.value,
                        ).emit()
                    },
                    placeholder = "title",
                    enabled = enabled,
                    modifier = Modifier.weight(0.40f),
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.size(14.dp),
                )
                CompactCodeTextField(
                    value = row.value,
                    onValueChange = { value ->
                        ToolSettingsUiIntent.UpdateToolField(
                            index = index,
                            key = row.key,
                            value = value,
                        ).emit()
                    },
                    placeholder = "/title",
                    enabled = enabled,
                    modifier = Modifier.weight(0.60f),
                )
                IconButton(
                    onClick = { ToolSettingsUiIntent.RemoveToolField(index).emit() },
                    enabled = enabled,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.80f),
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}

/** 极窄屏或大字号下的字段提取堆叠列表，保障长路径与删除按钮始终清晰可达。 */
@Composable
private fun FieldMappingStackedLayout(
    fields: List<KeyValueDraft>,
    enabled: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    val fieldNameLabel = stringResource(R.string.tool_settings_field_name)
    val sourcePathLabel = stringResource(R.string.tool_settings_field_pointer)
    // 逐条以独立子卡纵向排布字段名与来源路径，彻底规避超窄视口下的横向挤压。
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        fields.forEachIndexed { index, row ->
            FieldMappingStackedCard(
                index = index,
                row = row,
                fieldNameLabel = fieldNameLabel,
                sourcePathLabel = sourcePathLabel,
                enabled = enabled,
                emit = emit,
            )
        }
    }
}

/** 超窄屏下单条提取字段的纵向编辑子卡。 */
@Composable
private fun FieldMappingStackedCard(
    index: Int,
    row: KeyValueDraft,
    fieldNameLabel: String,
    sourcePathLabel: String,
    enabled: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 顶部并列输出字段名与删除按钮，底部整行保留给较长的 JSON Pointer 来源路径。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CompactLabeledCodeField(
                    label = fieldNameLabel,
                    value = row.key,
                    placeholder = "title",
                    enabled = enabled,
                    onValueChange = { value ->
                        ToolSettingsUiIntent.UpdateToolField(
                            index = index,
                            key = value,
                            value = row.value,
                        ).emit()
                    },
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { ToolSettingsUiIntent.RemoveToolField(index).emit() },
                    enabled = enabled,
                    modifier = Modifier
                        .padding(bottom = 4.dp)
                        .size(30.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.80f),
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            CompactLabeledCodeField(
                label = sourcePathLabel,
                value = row.value,
                placeholder = "/title",
                enabled = enabled,
                onValueChange = { value ->
                    ToolSettingsUiIntent.UpdateToolField(
                        index = index,
                        key = row.key,
                        value = value,
                    ).emit()
                },
            )
        }
    }
}

/** 带单行顶置小标题的紧凑等宽输入框，消除 OutlinedTextField 窄列浮动标签碰撞。 */
@Composable
private fun CompactLabeledCodeField(
    label: String,
    value: String,
    placeholder: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 静态单行标题位于输入盒上方，避免标签超长时挤占边框缺口。
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        CompactCodeTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            enabled = enabled,
        )
    }
}

/** 紧凑单行等宽输入框，统一处理焦点描边、占位示例及高透明弹窗可见度下限。 */
@Composable
private fun CompactCodeTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val controlOpacity = LocalDialogControlOpacity.current ?: 1f
    val borderOpacity = controlOpacity.coerceAtLeast(0.25f)
    val shape = RoundedCornerShape(10.dp)
    val containerColor = MaterialTheme.colorScheme.surface.copy(
        alpha = (if (enabled) 0.72f else 0.40f) * controlOpacity,
    )
    val borderColor = if (focused) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.85f * borderOpacity)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f * borderOpacity)
    }
    val textColor = if (enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
    }
    // 将背景、描边与内边距置于 decorationBox 内，保证整块区域均可响应点击聚焦。
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(
            fontFamily = FontFamily.Monospace,
            color = textColor,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focusState -> focused = focusState.isFocused },
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 38.dp)
                    .clip(shape)
                    .background(containerColor)
                    .border(
                        width = if (focused) 1.5.dp else 0.8.dp,
                        color = borderColor,
                        shape = shape,
                    )
                    .padding(horizontal = 9.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                innerTextField()
            }
        },
    )
}
