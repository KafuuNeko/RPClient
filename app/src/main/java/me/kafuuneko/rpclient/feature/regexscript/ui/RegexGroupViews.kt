@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package me.kafuuneko.rpclient.feature.regexscript.ui

import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.regexscript.presentation.GroupAction
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptDialogState.GroupForm
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiIntent
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiState.Normal
import me.kafuuneko.rpclient.libs.regex.RegexGroupInfo
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField

/** 全局使用本地化名称，同名普通组用主键区分。 */
@Composable
internal fun RegexGroupInfo.label() =
    if (id == 0L) stringResource(R.string.regex_scope_global) else "$name  ·  #$id"

/** 全局组无需被显式引用。普通组在详情和删除确认中列出各类引用。 */
@Composable
private fun RegexGroupInfo.usage(size: Int = this.size): String =
    if (id == 0L) stringResource(R.string.regex_global_size, size)
    else stringResource(R.string.regex_usage, size, references)

@Composable
private fun ReferenceDetails(group: RegexGroupInfo) {
    if (group.references == 0) return
    Text(
        stringResource(
            R.string.regex_references,
            group.characters,
            group.presets,
            group.selections
        ),
        style = MaterialTheme.typography.bodySmall
    )
    Text(stringResource(R.string.regex_shared), style = MaterialTheme.typography.bodySmall)
}

private typealias Emit = (RegexScriptUiIntent) -> Unit

/** 管理与绑定共用同一目录，自动来源和草稿顺序始终分开展示。 */
internal fun LazyListScope.groupCatalog(state: Normal, emit: Emit) {
    val settings = state.settings
    item {
        if (settings != null) BindingHeader(state, emit)
        else BooleanRow(stringResource(R.string.regex_stream), state.enabled) {
            emit(
                RegexScriptUiIntent.SetEnabled(it)
            )
        }
    }
    item {
        PageOutlinedTextField(
            value = state.query,
            onValueChange = { emit(RegexScriptUiIntent.Search(it)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.content_search_submit)) })
    }

    // 组名称进入条目页，选择控件仅更新本页草稿。
    items(items = state.visibleGroups, key = { "group-" + it.id }) { group ->
        AppCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (settings != null && group.id > 0) Checkbox(
                        checked = group.id in state.chosen,
                        onCheckedChange = { emit(RegexScriptUiIntent.ToggleGroup(group.id)) })
                    Column(
                        modifier = Modifier.weight(1f)
                            .clickable { emit(RegexScriptUiIntent.OpenGroup(group.id)) }
                            .padding(6.dp)
                    ) {
                        Text(group.label(), style = MaterialTheme.typography.titleMedium)
                        Text(
                            group.usage(),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    IconButton(onClick = { emit(RegexScriptUiIntent.OpenGroup(group.id)) }) {
                        Icon(
                            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = stringResource(R.string.regex_script_title)
                        )
                    }
                }
                if (group.id > 0) GroupActions(group, state, emit)
            }
        }
    }
}

@Composable
private fun GroupActions(group: RegexGroupInfo, state: Normal, emit: Emit) {
    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        if (state.settings == null && state.query.isBlank()) {
            OrderButtons(group.id, state.groups[1].id, state.groups.last().id, emit)
        }
        if (state.settings == null) IconButton(onClick = {
            emit(
                RegexScriptUiIntent.Manage(
                    GroupAction.Rename,
                    group
                )
            )
        }) {
            Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.rename))
        }
        IconButton(onClick = { emit(RegexScriptUiIntent.Manage(GroupAction.Copy, group)) }) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = stringResource(R.string.copy))
        }
        if (state.settings == null) IconButton(onClick = {
            emit(
                RegexScriptUiIntent.Manage(
                    GroupAction.Delete,
                    group
                )
            )
        }) {
            Icon(
                Icons.Rounded.Delete,
                contentDescription = stringResource(R.string.delete),
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}

@Composable
private fun OrderButtons(id: Long, first: Long, last: Long, emit: Emit) {
    IconButton(enabled = id != first, onClick = { emit(RegexScriptUiIntent.ShiftGroup(id, -1)) }) {
        Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = stringResource(R.string.move_up))
    }
    IconButton(enabled = id != last, onClick = { emit(RegexScriptUiIntent.ShiftGroup(id, 1)) }) {
        Icon(
            Icons.Rounded.KeyboardArrowDown,
            contentDescription = stringResource(R.string.move_down)
        )
    }
}

@Composable
private fun BindingHeader(state: Normal, emit: Emit) {
    val settings = state.settings ?: return
    val type = settings.target.type
    val groups = state.groups.associateBy { it.id }
    fun name(id: Long) = (groups[id]?.name.orEmpty() + " #" + id).trim()
    val single = type == RegexOwnerType.Character || type == RegexOwnerType.Preset
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (settings.damaged) Text(
            stringResource(R.string.regex_invalid),
            color = MaterialTheme.colorScheme.error
        )
        if (type == RegexOwnerType.Preset) {
            Text(
                stringResource(R.string.regex_preset_hint),
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (type == RegexOwnerType.Story) {
            BooleanRow(stringResource(R.string.regex_enabled), state.enabled) {
                emit(
                    RegexScriptUiIntent.SetEnabled(it)
                )
            }
            Text(
                stringResource(R.string.regex_story_hint),
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (type == RegexOwnerType.Character && state.chosen.isNotEmpty()) {
            BooleanRow(stringResource(R.string.regex_authorization), state.enabled) {
                emit(
                    RegexScriptUiIntent.SetEnabled(it)
                )
            }
        }
        // 只读列出继承组，显式选中同组时允许独立移除。
        if (!single) {
            Text(stringResource(R.string.regex_chain), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.regex_scope_global))
            settings.preset?.let { preset ->
                if (preset.groupId != null) Text(
                    stringResource(R.string.preset) + " · " + preset.name + " → " + name(
                        preset.groupId
                    )
                )
            }
            settings.characters.forEach { actor ->
                if (actor.groupId != null) Text(
                    actor.name + " → " + name(actor.groupId) + " · " +
                        stringResource(if (actor.authorized) R.string.enabled else R.string.disabled)
                )
            }
            Text(
                stringResource(R.string.regex_manual),
                style = MaterialTheme.typography.titleMedium
            )
            if (type != RegexOwnerType.Story) Text(
                stringResource(R.string.regex_manual_hint),
                style = MaterialTheme.typography.bodySmall
            )
        }
        state.chosen.forEach { id ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    state.groups.firstOrNull { it.id == id }?.label() ?: "#$id",
                    modifier = Modifier.weight(1f)
                )
                if (!single) OrderButtons(id, state.chosen.first(), state.chosen.last(), emit)
                IconButton(onClick = { emit(RegexScriptUiIntent.ToggleGroup(id)) }) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = stringResource(R.string.picker_remove_selection)
                    )
                }
            }
        }
    }
}

/** 组内批量操作按页面选择的本地行号提交。 */
@Composable
internal fun GroupSummary(state: Normal, emit: Emit) {
    val group = state.group ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(group.usage(state.scripts.size))
        ReferenceDetails(group)
        if (state.selected.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PageOutlinedButton(onClick = { emit(RegexScriptUiIntent.Manage(GroupAction.Move)) }) {
                    Text(stringResource(R.string.regex_move))
                }
                PageOutlinedButton(onClick = { emit(RegexScriptUiIntent.Manage(GroupAction.CopyEntries)) }) {
                    Text(stringResource(R.string.copy))
                }
                PageOutlinedButton(onClick = { emit(RegexScriptUiIntent.ExportClick) }) {
                    Text(stringResource(R.string.json_export_label) + " (" + state.selected.size + ")")
                }
            }
        }
    }
}

/** 导入和跨组操作共享目标选择器，写入全局前再次显示影响。 */
@Composable
internal fun GroupFormDialog(page: Normal, form: GroupForm, emit: Emit) {
    val title = when (form.action) {
        GroupAction.Create -> R.string.regex_new_group
        GroupAction.Rename -> R.string.rename
        GroupAction.Move -> R.string.regex_move
        GroupAction.Copy, GroupAction.CopyEntries -> R.string.copy
        GroupAction.Delete -> R.string.delete
        GroupAction.Import -> R.string.tool_settings_import
    }
    val transfer = form.action == GroupAction.Move || form.action == GroupAction.CopyEntries
    val importing = form.action == GroupAction.Import
    val deleting = form.action == GroupAction.Delete
    val nameRequired = !transfer && !deleting && form.destination == null
    // 新建组与全局组使用不同选项，缺少明确目标时禁止移动。
    AppDialogScaffold(
        title = stringResource(title),
        onDismissRequest = { emit(RegexScriptUiIntent.DismissDialog) },
        confirmEnabled = (!nameRequired || form.name.isNotBlank()) && (!transfer || form.destination != null),
        confirmIsDestructive = deleting,
        scrollableContent = true,
        onConfirm = { emit(RegexScriptUiIntent.ConfirmGroup) }
    ) {
        if (deleting && form.group != null) {
            Text(form.group.label())
            Text(form.group.usage())
            ReferenceDetails(form.group)
        }
        if (importing) Text(form.summary)
        if (transfer || importing) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            fun select(id: Long?) =
                emit(RegexScriptUiIntent.ChangeGroupForm(form.copy(destination = id)))
            if (importing) AppFilterChip(
                selected = form.destination == null,
                onClick = { select(null) },
                label = stringResource(R.string.regex_new_group)
            )
            page.groups.forEach { group ->
                if (!transfer || page.group?.id != group.id) AppFilterChip(
                    selected = form.destination == group.id,
                    onClick = { select(group.id) },
                    label = group.label()
                )
            }
        }
        if (form.destination == 0L) Text(
            stringResource(R.string.regex_global_warning),
            color = MaterialTheme.colorScheme.error
        )
        if (nameRequired) PageOutlinedTextField(value = form.name, onValueChange = {
            emit(RegexScriptUiIntent.ChangeGroupForm(form.copy(name = it)))
        }, label = { Text(stringResource(R.string.name)) }, singleLine = true)
    }
}

/** 实际链试跑使用已保存的设置，群聊可指定本次作者。 */
@Composable
internal fun TestOptions(state: Normal, emit: Emit) {
    val options = state.options
    if (state.group == null) {
        Text(stringResource(R.string.regex_saved_chain))
        if (state.settings?.target?.type == RegexOwnerType.Story) {
            Text(
                stringResource(R.string.regex_story_test),
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (state.settings?.target?.type == RegexOwnerType.Group) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AppFilterChip(
                    selected = options.speaker == null,
                    onClick = { emit(RegexScriptUiIntent.ChangeTest(options.copy(speaker = null))) },
                    label = stringResource(R.string.regex_placement_user)
                )
                state.settings.characters.forEach { actor ->
                    AppFilterChip(
                        selected = options.speaker == actor.id,
                        onClick = { emit(RegexScriptUiIntent.ChangeTest(options.copy(speaker = actor.id))) },
                        label = actor.name + " #" + actor.id
                    )
                }
            }
        }
    }
    // 测试字段不会写入人设或会话。
    BooleanRow(stringResource(R.string.regex_run_on_edit), options.editing) {
        emit(RegexScriptUiIntent.ChangeTest(options.copy(editing = it)))
    }
    PageOutlinedTextField(
        value = options.depth,
        onValueChange = { emit(RegexScriptUiIntent.ChangeTest(options.copy(depth = it))) },
        label = { Text(stringResource(R.string.entry_depth)) },
        singleLine = true
    )
    PageOutlinedTextField(
        value = options.user,
        onValueChange = { emit(RegexScriptUiIntent.ChangeTest(options.copy(user = it))) },
        label = { Text("{{user}}") },
        singleLine = true
    )
    PageOutlinedTextField(
        value = options.character,
        onValueChange = { emit(RegexScriptUiIntent.ChangeTest(options.copy(character = it))) },
        label = { Text("{{char}}") },
        singleLine = true
    )
    PageOutlinedTextField(
        value = options.group,
        onValueChange = { emit(RegexScriptUiIntent.ChangeTest(options.copy(group = it))) },
        label = { Text("{{group}}") },
        singleLine = true
    )
}
