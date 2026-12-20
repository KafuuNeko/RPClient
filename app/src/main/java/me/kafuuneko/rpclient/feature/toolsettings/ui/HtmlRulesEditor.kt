package me.kafuuneko.rpclient.feature.toolsettings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HtmlDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HtmlFieldDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.libs.agent.connection.FieldOperation
import me.kafuuneko.rpclient.libs.agent.connection.FieldTransform
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField

/** 显示结果容器、页面状态标志和逐条提取规则。 */
@Composable
internal fun HtmlRulesEditor(
    draft: HtmlDraft, enabled: Boolean, emit: ToolSettingsUiIntent.() -> Unit
) {
    // 状态选择器可以留空，只有显式匹配空结果页才将未命中视为成功。
    EditorSectionCard {
        RuleInput(draft.item, R.string.tool_settings_css_item, enabled, ".result") {
            ToolSettingsUiIntent.ChangeHtmlSelectors(it, draft.empty, draft.challenge).emit()
        }
        RuleInput(draft.empty, R.string.tool_settings_css_empty, enabled, ".no-results") {
            ToolSettingsUiIntent.ChangeHtmlSelectors(draft.item, it, draft.challenge).emit()
        }
        RuleInput(draft.challenge, R.string.tool_settings_css_challenge, enabled, "#challenge") {
            ToolSettingsUiIntent.ChangeHtmlSelectors(draft.item, draft.empty, it).emit()
        }
    }
    // 字段卡片按输出顺序排列；不使用字段名作键，允许编辑中的临时重名。
    SectionHeaderWithAddAction(
        title = stringResource(R.string.tool_settings_fields_title),
        count = draft.fields.size, enabled = enabled && draft.fields.size < 32,
        onAdd = { ToolSettingsUiIntent.AddHtmlField.emit() }
    )
    draft.fields.forEachIndexed { index, field ->
        FieldCard(
            field = field, enabled = enabled,
            onChange = { ToolSettingsUiIntent.UpdateHtmlField(index, it).emit() },
            onRemove = { ToolSettingsUiIntent.RemoveHtmlField(index).emit() }
        )
    }
}

/** 元素选择器留空时使用条目自身，属性名留空时提取可见文本。 */
@Composable
private fun FieldCard(
    field: HtmlFieldDraft,
    enabled: Boolean,
    onChange: (HtmlFieldDraft) -> Unit,
    onRemove: () -> Unit
) {
    val rule = field.rule
    EditorSectionCard {
        // 输出键和删除按钮同排，长选择器单独占一行。
        Row(verticalAlignment = Alignment.CenterVertically) {
            PageOutlinedTextField(
                value = field.name, onValueChange = { onChange(field.copy(name = it)) },
                label = { Text(stringResource(R.string.tool_settings_field_name)) },
                enabled = enabled, singleLine = true, modifier = Modifier.weight(1f)
            )
            RemoveRule(enabled, onRemove)
        }
        RuleInput(rule.selector, R.string.tool_settings_css_selector, enabled, "a[href]") {
            onChange(field.copy(rule = rule.copy(selector = it)))
        }
        RuleInput(rule.attribute, R.string.tool_settings_css_attribute, enabled, "href") {
            onChange(field.copy(rule = rule.copy(attribute = it)))
        }
        // 顺序即执行顺序。参数与对应操作一起添加和移除。
        TransformList(steps = rule.transforms, enabled = enabled) {
            onChange(field.copy(rule = rule.copy(transforms = it)))
        }
    }
}

@Composable
private fun RuleInput(
    value: String,
    label: Int,
    enabled: Boolean,
    hint: String,
    onChange: (String) -> Unit
) {
    PageOutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(stringResource(label)) },
        placeholder = { Text(hint) }, enabled = enabled, singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

/** 有序的字段转换列表仅提供受支持的操作，不接受脚本。 */
@Composable
private fun TransformList(
    steps: List<FieldTransform>, enabled: Boolean, onChange: (List<FieldTransform>) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    steps.forEachIndexed { index, step ->
        // 带参数的操作就地显示其输入框，避免同一列表重复占用标题行。
        Row(
            modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val label = stringResource(step.op.label())
            if (step.op.takesArgument) {
                PageOutlinedTextField(
                    value = step.argument,
                    onValueChange = { value ->
                        onChange(steps.mapIndexed { i, old -> if (i == index) old.copy(argument = value) else old })
                    },
                    label = { Text(label) }, placeholder = { Text(step.op.hint()) },
                    singleLine = true, enabled = enabled, modifier = Modifier.weight(1f)
                )
            } else Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            RemoveRule(enabled) { onChange(steps.filterIndexed { i, _ -> i != index }) }
        }
    }
    // 菜单锚定在按钮下方，避免横向排列所有操作。
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled && steps.size < 8) {
            Text(stringResource(R.string.tool_settings_add_transform))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            FieldOperation.entries.forEach { op ->
                DropdownMenuItem(
                    text = { Text(stringResource(op.label())) },
                    onClick = {
                        expanded = false
                        onChange(steps + FieldTransform(op))
                    }
                )
            }
        }
    }
}

@Composable
private fun RemoveRule(enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            imageVector = Icons.Rounded.Delete,
            contentDescription = stringResource(R.string.delete)
        )
    }
}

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
