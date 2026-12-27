package me.kafuuneko.rpclient.feature.toolsettings.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HtmlDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HtmlFieldDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.libs.agent.connection.FieldOperation
import me.kafuuneko.rpclient.libs.agent.connection.FieldTransform
import me.kafuuneko.rpclient.libs.agent.connection.HtmlField
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField

/**
 * HTML 响应规则编辑区，按容器选择器与提取字段两组分组卡片组织配置。
 *
 * @param draft 当前 HTML 选择器与字段规则草稿。
 * @param enabled 是否允许编辑。
 * @param emit 将字段增删改意图派发至 ViewModel。
 */
@Composable
internal fun HtmlRulesEditor(
    draft: HtmlDraft,
    enabled: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 状态选择器可以留空，只有显式匹配空结果页才将未命中视为成功。
    EditorSectionCard {
        RuleInput(
            value = draft.item,
            label = R.string.tool_settings_css_item,
            enabled = enabled,
            hint = ".result",
            onChange = { value ->
                ToolSettingsUiIntent.ChangeHtmlSelectors(
                    item = value,
                    empty = draft.empty,
                    challenge = draft.challenge,
                ).emit()
            },
        )
        RuleInput(
            value = draft.empty,
            label = R.string.tool_settings_css_empty,
            enabled = enabled,
            hint = ".no-results",
            onChange = { value ->
                ToolSettingsUiIntent.ChangeHtmlSelectors(
                    item = draft.item,
                    empty = value,
                    challenge = draft.challenge,
                ).emit()
            },
        )
        RuleInput(
            value = draft.challenge,
            label = R.string.tool_settings_css_challenge,
            enabled = enabled,
            hint = "#challenge",
            onChange = { value ->
                ToolSettingsUiIntent.ChangeHtmlSelectors(
                    item = draft.item,
                    empty = draft.empty,
                    challenge = value,
                ).emit()
            },
        )
    }
    // 提取字段收拢在统一分组卡内，与 JSON 模式的字段映射区保持一致视觉层次。
    EditorSectionCard {
        SectionHeaderWithAddAction(
            title = stringResource(R.string.tool_settings_fields_title),
            count = draft.fields.size,
            enabled = enabled && draft.fields.size < 32,
            onAdd = { ToolSettingsUiIntent.AddHtmlField.emit() },
        )
        if (draft.fields.isNotEmpty()) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
            )
            // 字段卡片按输出顺序排列；不使用字段名作键，允许编辑中的临时重名。
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                draft.fields.forEachIndexed { index, field ->
                    FieldCard(
                        field = field,
                        enabled = enabled,
                        onChange = { updated ->
                            ToolSettingsUiIntent.UpdateHtmlField(index = index, field = updated)
                                .emit()
                        },
                        onRemove = { ToolSettingsUiIntent.RemoveHtmlField(index = index).emit() },
                    )
                }
            }
        }
    }
}

/** 单条 HTML 字段提取子卡；元素选择器留空时使用条目自身，属性名留空时提取可见文本。 */
@Composable
private fun FieldCard(
    field: HtmlFieldDraft,
    enabled: Boolean,
    onChange: (HtmlFieldDraft) -> Unit,
    onRemove: () -> Unit,
) {
    val rule = field.rule
    // 复用浅色嵌套子卡区分相邻提取字段，样式对齐参数绑定条目卡。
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
            // 输出键与紧凑删除按钮同排，长选择器单独占一行。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PageOutlinedTextField(
                    value = field.name,
                    onValueChange = { value -> onChange(field.copy(name = value)) },
                    label = { Text(text = stringResource(R.string.tool_settings_field_name)) },
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                    enabled = enabled,
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                )
                RemoveRuleButton(
                    enabled = enabled,
                    onClick = onRemove,
                )
            }
            RuleInput(
                value = rule.selector,
                label = R.string.tool_settings_css_selector,
                enabled = enabled,
                hint = "a[href]",
                onChange = { value -> onChange(field.copy(rule = rule.copy(selector = value))) },
            )
            RuleInput(
                value = rule.attribute,
                label = R.string.tool_settings_css_attribute,
                enabled = enabled,
                hint = "href",
                onChange = { value -> onChange(field.copy(rule = rule.copy(attribute = value))) },
            )
            // 顺序即执行顺序，参数与对应转换操作一并添加或移除。
            TransformList(
                steps = rule.transforms,
                enabled = enabled,
                onChange = { steps -> onChange(field.copy(rule = rule.copy(transforms = steps))) },
            )
        }
    }
}

/** 等宽 CSS 选择器或属性名输入框，风格对齐 HTTP 工具编辑器的路径输入框。 */
@Composable
private fun RuleInput(
    value: String,
    @StringRes label: Int,
    enabled: Boolean,
    hint: String,
    onChange: (String) -> Unit,
) {
    // 选择器中的空格可能改变匹配范围，原样保留用户输入。
    PageOutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(text = stringResource(label)) },
        placeholder = { Text(text = hint) },
        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
        enabled = enabled,
        singleLine = true,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 有序字段转换步骤列表，仅提供受支持的内建转换，不接受任意脚本。 */
@Composable
private fun TransformList(
    steps: List<FieldTransform>,
    enabled: Boolean,
    onChange: (List<FieldTransform>) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        steps.forEachIndexed { index, step ->
            // 带参数的操作就地展示输入框，无参数操作用轻量圆角标签承载。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val label = stringResource(step.op.label())
                if (step.op.takesArgument) {
                    PageOutlinedTextField(
                        value = step.argument,
                        onValueChange = { value ->
                            onChange(
                                steps.mapIndexed { stepIndex, old ->
                                    if (stepIndex == index) old.copy(argument = value) else old
                                },
                            )
                        },
                        label = { Text(text = label) },
                        placeholder = { Text(text = step.op.hint()) },
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                        singleLine = true,
                        enabled = enabled,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    AppSurface(
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.50f),
                        border = BorderStroke(
                            width = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
                        ),
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        )
                    }
                }
                RemoveRuleButton(
                    enabled = enabled,
                    onClick = {
                        onChange(steps.filterIndexed { stepIndex, _ -> stepIndex != index })
                    },
                )
            }
        }
        // 菜单锚定在按钮下方，避免横向排列全部转换操作。
        Box {
            TextButton(
                onClick = { expanded = true },
                enabled = enabled && steps.size < 8,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = stringResource(R.string.tool_settings_add_transform),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                FieldOperation.entries.forEach { op ->
                    DropdownMenuItem(
                        text = { Text(text = stringResource(op.label())) },
                        onClick = {
                            expanded = false
                            onChange(steps + FieldTransform(op))
                        },
                    )
                }
            }
        }
    }
}

/** 统一的紧凑删除图标按钮，与同弹窗其他映射区保持视觉一致。 */
@Composable
private fun RemoveRuleButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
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

@StringRes
private fun FieldOperation.label(): Int = when (this) {
    FieldOperation.Trim -> R.string.tool_settings_trim
    FieldOperation.ResolveUrl -> R.string.tool_settings_resolve
    FieldOperation.Unwrap -> R.string.tool_settings_unwrap
    FieldOperation.QueryParam -> R.string.tool_settings_param
    FieldOperation.UrlDecode -> R.string.tool_settings_decode
    FieldOperation.StripHtml -> R.string.tool_settings_strip
    FieldOperation.Fallback -> R.string.tool_settings_fallback
}

private fun FieldOperation.hint(): String = when (this) {
    FieldOperation.Unwrap -> "https://example.org/go?url"
    FieldOperation.QueryParam -> "url"
    else -> ""
}

/** 预览搜索结果的链接提取规则及多步字段变换。 */
@Preview(name = "HtmlRulesEditor - Light", showBackground = true, widthDp = 380)
@Composable
private fun HtmlRulesEditorPreview() {
    AppTheme(dynamicColor = false) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 用重复的搜索结果节点预览条目选择与字段提取。
            HtmlRulesEditor(
                draft = HtmlDraft(
                    item = ".result",
                    empty = ".no-results",
                    fields = listOf(
                        HtmlFieldDraft(
                            name = "url",
                            rule = HtmlField(
                                selector = "a.result__a",
                                attribute = "href",
                                transforms = listOf(
                                    // 使用连续处理步骤检查变换顺序与长参数的布局。
                                    FieldTransform(FieldOperation.Trim),
                                    FieldTransform(FieldOperation.QueryParam, "uddg"),
                                ),
                            ),
                        ),
                    ),
                ),
                enabled = true,
                emit = {},
            )
        }
    }
}
