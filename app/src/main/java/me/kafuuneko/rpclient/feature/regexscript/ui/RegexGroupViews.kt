package me.kafuuneko.rpclient.feature.regexscript.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.regexscript.presentation.GroupAction
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexGroupPickerState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexImportStats
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptDialogState.GroupForm
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiIntent
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiState.Normal
import me.kafuuneko.rpclient.libs.regex.RegexBinding
import me.kafuuneko.rpclient.libs.regex.RegexGroupInfo
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.dialog.DialogBadgeTone
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AccentVioletColor
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.PageLinearProgressIndicator
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpCheckBadge
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpMetaPill
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpSettingsSwitchTile
import me.kafuuneko.rpclient.ui.widgets.RpTagPill
import me.kafuuneko.rpclient.ui.widgets.SettingsActionRow
import me.kafuuneko.rpclient.ui.widgets.SettingsSection
import me.kafuuneko.rpclient.ui.widgets.draggableLazyListScrollIndicator
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor

private typealias Emit = (RegexScriptUiIntent) -> Unit

/** 全局组使用本地化名称，普通组仅在存在同名时展示主键消歧。 */
@Composable
internal fun RegexGroupInfo.displayLabel(duplicateNames: Set<String>): String = when {
    id == 0L -> stringResource(R.string.regex_scope_global)
    name in duplicateNames -> "$name · #$id"
    else -> name
}

/** 组规则条数与引用数摘要文案。 */
@Composable
internal fun RegexGroupInfo.usageText(size: Int = this.size): String =
    if (id == 0L) stringResource(R.string.regex_global_size, size)
    else stringResource(R.string.regex_usage, size, references)

/**
 * 单聊、群聊与故事共用的正则生效链与附加组配置页。
 *
 * 对齐项目现有的会话世界书设置模式：
 * - 上半区以只读结构化卡片展示自动生效来源及角色授权状态；
 * - 下半区仅维护当前已手选的附加正则组及执行顺序，使用关闭图标移除；
 * - 新增附加组通过“添加正则组”拉起可检索多选弹窗，不直接平铺整个正则组库。
 */
@Composable
internal fun RegexSessionSettingsScreen(
    state: Normal,
    emit: Emit,
) {
    val settings = state.settings ?: return
    val type = settings.target.type
    val groupsById = remember(state.groups) { state.groups.associateBy { it.id } }
    val globalSize = groupsById[0L]?.size ?: 0
    val autoGroupIds = remember(settings) {
        buildSet {
            add(0L)
            settings.preset?.groupId?.let(::add)
            settings.characters.filter { it.authorized }.mapNotNull { it.groupId }.forEach(::add)
        }
    }
    val isStoryDisabled = type == RegexOwnerType.Story && !state.enabled
    val titleRes = when (type) {
        RegexOwnerType.Chat -> R.string.regex_settings_chat_title
        RegexOwnerType.Group -> R.string.regex_settings_group_title
        RegexOwnerType.Story -> R.string.regex_settings_story_title
        else -> R.string.regex_groups
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor()),
    ) {
        AppTopBar(
            title = stringResource(titleRes),
            onBack = { emit(RegexScriptUiIntent.Back) },
            actions = {
                IconButton(onClick = { emit(RegexScriptUiIntent.OpenDebugger) }) {
                    Icon(
                        imageVector = Icons.Rounded.Science,
                        contentDescription = stringResource(R.string.regex_debugger_title),
                    )
                }
                TextButton(onClick = { emit(RegexScriptUiIntent.SaveSelection) }) {
                    Text(stringResource(R.string.save))
                }
            },
        )
        if (state.transferInProgress) {
            PageLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        RpLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    insets = WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (settings.ownerName.isNotBlank()) {
                item(key = "host_subtitle") {
                    RpMetaPill(text = settings.ownerName)
                }
            }

            if (settings.damaged) {
                item(key = "damaged_banner") {
                    StatusNoticeBanner(
                        icon = Icons.Rounded.WarningAmber,
                        text = stringResource(R.string.regex_damaged_notice),
                        isError = true,
                    )
                }
            }

            if (type == RegexOwnerType.Story) {
                item(key = "story_master_switch") {
                    RpSettingsGroup {
                        RpSettingsSwitchTile(
                            title = stringResource(R.string.regex_story_enable_title),
                            subtitle = stringResource(R.string.regex_story_hint),
                            icon = Icons.Rounded.Code,
                            iconColor = AccentVioletColor,
                            iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
                            checked = state.enabled,
                            onCheckedChange = { checked ->
                                emit(RegexScriptUiIntent.SetEnabled(checked))
                            },
                        )
                    }
                }
                if (isStoryDisabled) {
                    item(key = "story_disabled_notice") {
                        StatusNoticeBanner(
                            icon = Icons.Rounded.Info,
                            text = stringResource(R.string.regex_story_disabled_notice),
                            isError = false,
                        )
                    }
                }
            }

            // 上半区：只读展示自动生效来源，按实际执行优先级排列。
            item(key = "auto_chain") {
                Box(modifier = Modifier.alpha(if (isStoryDisabled) 0.58f else 1f)) {
                    SettingsSection(title = stringResource(R.string.regex_auto_sources_title)) {
                        AutoSourceRow(
                            step = 1,
                            icon = Icons.Rounded.Public,
                            sourceLabel = stringResource(R.string.regex_scope_global),
                            groupName = stringResource(R.string.regex_scope_global),
                            detail = stringResource(R.string.regex_global_size, globalSize),
                            onClick = { emit(RegexScriptUiIntent.OpenGroup(0L)) },
                        )

                        val preset = settings.preset
                        val presetGroup = preset?.groupId?.let { groupsById[it] }
                        AutoSourceRow(
                            step = 2,
                            icon = Icons.Rounded.Tune,
                            sourceLabel = stringResource(R.string.preset),
                            groupName = presetGroup?.displayLabel(state.duplicateGroupNames)
                                ?: stringResource(R.string.regex_unbound),
                            detail = preset?.name.orEmpty(),
                            muted = presetGroup == null,
                            onClick = presetGroup?.let { group ->
                                { emit(RegexScriptUiIntent.OpenGroup(group.id)) }
                            },
                        )

                        val boundActors = settings.characters.filter { it.groupId != null }
                        if (boundActors.isEmpty()) {
                            AutoSourceRow(
                                step = 3,
                                icon = Icons.Rounded.Person,
                                sourceLabel = stringResource(R.string.regex_scope_character),
                                groupName = stringResource(R.string.regex_unbound),
                                detail = if (type == RegexOwnerType.Group) {
                                    stringResource(R.string.regex_group_speaker_hint)
                                } else {
                                    ""
                                },
                                muted = true,
                                onClick = null,
                            )
                        } else {
                            boundActors.forEachIndexed { idx, actor ->
                                CharacterAutoSourceRow(
                                    step = if (idx == 0) 3 else null,
                                    actor = actor,
                                    group = actor.groupId?.let { groupsById[it] },
                                    duplicateNames = state.duplicateGroupNames,
                                    isGroupChat = type == RegexOwnerType.Group,
                                    onClick = actor.groupId?.let { groupId ->
                                        { emit(RegexScriptUiIntent.OpenGroup(groupId)) }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // 下半区：仅展示已手选的附加组及执行顺序，通过弹窗按需检索添加。
            item(key = "manual_groups") {
                Box(modifier = Modifier.alpha(if (isStoryDisabled) 0.58f else 1f)) {
                    SettingsSection(title = stringResource(R.string.regex_manual)) {
                        if (type != RegexOwnerType.Story) {
                            Text(
                                text = stringResource(R.string.regex_manual_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (state.chosen.isEmpty()) {
                            Text(
                                text = stringResource(R.string.regex_manual_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 4.dp),
                            )
                        } else {
                            state.chosen.forEachIndexed { index, groupId ->
                                val group = groupsById[groupId]
                                ChosenExtraGroupRow(
                                    order = index + 1,
                                    title = group?.displayLabel(state.duplicateGroupNames)
                                        ?: "#$groupId",
                                    subtitle = group?.usageText().orEmpty(),
                                    duplicatedWithAuto = groupId in autoGroupIds,
                                    canMoveUp = index > 0,
                                    canMoveDown = index < state.chosen.lastIndex,
                                    onOpen = { emit(RegexScriptUiIntent.OpenGroup(groupId)) },
                                    onMoveUp = {
                                        emit(
                                            RegexScriptUiIntent.ShiftGroup(
                                                groupId,
                                                -1
                                            )
                                        )
                                    },
                                    onMoveDown = {
                                        emit(
                                            RegexScriptUiIntent.ShiftGroup(
                                                groupId,
                                                1
                                            )
                                        )
                                    },
                                    onRemove = { emit(RegexScriptUiIntent.ToggleGroup(groupId)) },
                                )
                            }
                        }

                        val availableCount = state.groups.count { it.id > 0L }
                        SettingsActionRow(
                            icon = Icons.Rounded.Add,
                            title = stringResource(R.string.regex_add_extra_groups),
                            enabled = availableCount > 0,
                            onClick = { emit(RegexScriptUiIntent.OpenGroupPicker) },
                        )
                        if (availableCount == 0) {
                            Text(
                                text = stringResource(R.string.regex_no_custom_groups_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PageOutlinedButton(
                                onClick = {
                                    emit(
                                        RegexScriptUiIntent.Manage(
                                            action = GroupAction.Create,
                                            bindAfterConfirm = true,
                                        ),
                                    )
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.regex_new_group),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            PageOutlinedButton(
                                onClick = { emit(RegexScriptUiIntent.ImportClick) },
                                enabled = !state.transferInProgress,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FileDownload,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.tool_settings_import),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 角色与自定义预设共用的单选绑定页面。
 *
 * - 使用标准单选圆点（RadioButton），点击整行即选中，彻底区分“绑定选择”与“查看/编辑规则”；
 * - 顶部呈现当前绑定状态、角色独立安全授权与“复制为独立组”快捷入口；
 * - 隐藏不可绑定的全局组，显式提供“不绑定”选项。
 */
@Composable
internal fun RegexSingleBindingScreen(
    state: Normal,
    emit: Emit,
) {
    val settings = state.settings ?: return
    val isCharacter = settings.target.type == RegexOwnerType.Character
    val boundGroupId = state.chosen.singleOrNull()
    val boundGroup = boundGroupId?.let { id -> state.groups.firstOrNull { it.id == id } }
    val selectableGroups = remember(state.visibleGroups) {
        state.visibleGroups.filter { it.id > 0L }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor()),
    ) {
        AppTopBar(
            title = stringResource(
                if (isCharacter) {
                    R.string.regex_binding_character_title
                } else {
                    R.string.regex_binding_preset_title
                },
            ),
            onBack = { emit(RegexScriptUiIntent.Back) },
            actions = {
                TextButton(onClick = { emit(RegexScriptUiIntent.SaveSelection) }) {
                    Text(stringResource(R.string.save))
                }
            },
        )
        if (state.transferInProgress) {
            PageLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        RpLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    insets = WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (settings.ownerName.isNotBlank()) {
                item(key = "owner_pill") {
                    RpMetaPill(text = settings.ownerName)
                }
            }

            // 当前绑定状态与安全授权区。
            item(key = "current_binding") {
                SettingsSection(title = stringResource(R.string.regex_current_binding)) {
                    if (boundGroup == null) {
                        Text(
                            text = stringResource(R.string.regex_unbound_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        AppSurface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f),
                            border = BorderStroke(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                            ),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RpIconBubble(
                                        icon = Icons.Rounded.Code,
                                        size = 34.dp,
                                        iconSize = 18.dp,
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = boundGroup.displayLabel(state.duplicateGroupNames),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = boundGroup.usageText(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (boundGroup.references > 1) {
                                    Text(
                                        text = stringResource(R.string.regex_shared),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    PageOutlinedButton(
                                        onClick = {
                                            emit(RegexScriptUiIntent.OpenGroup(boundGroup.id))
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.regex_edit_rules),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    PageOutlinedButton(
                                        onClick = {
                                            emit(
                                                RegexScriptUiIntent.Manage(
                                                    action = GroupAction.Copy,
                                                    group = boundGroup,
                                                    bindAfterConfirm = true,
                                                ),
                                            )
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ContentCopy,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.regex_duplicate_and_bind),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (!isCharacter) {
                        Text(
                            text = stringResource(R.string.regex_preset_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (boundGroup != null) {
                        RpSettingsGroup(shape = RoundedCornerShape(14.dp)) {
                            RpSettingsSwitchTile(
                                title = stringResource(R.string.regex_authorization),
                                subtitle = stringResource(R.string.regex_authorization_hint),
                                icon = Icons.Rounded.Security,
                                iconColor = if (state.enabled) {
                                    AccentEmeraldColor
                                } else {
                                    AccentAmberColor
                                },
                                iconContainerColor = if (state.enabled) {
                                    AccentEmeraldColor.copy(alpha = 0.14f)
                                } else {
                                    AccentAmberColor.copy(alpha = 0.14f)
                                },
                                checked = state.enabled,
                                onCheckedChange = { checked ->
                                    emit(RegexScriptUiIntent.SetEnabled(checked))
                                },
                            )
                        }
                        if (state.authResetNotice && !state.enabled) {
                            StatusNoticeBanner(
                                icon = Icons.Rounded.WarningAmber,
                                text = stringResource(R.string.regex_auth_reset_notice),
                                isError = false,
                            )
                        }
                    }
                }
            }

            // 下方单选候选正则组区。
            item(key = "choose_binding") {
                SettingsSection(title = stringResource(R.string.regex_choose_group)) {
                    if (state.groups.count { it.id > 0L } > 4) {
                        RegexSearchBar(
                            query = state.query,
                            placeholder = stringResource(R.string.regex_search_groups_placeholder),
                            onQueryChange = { text -> emit(RegexScriptUiIntent.Search(text)) },
                        )
                    }

                    // 显式“不绑定”单选项，避免用户在单选模式下疑惑如何解除绑定。
                    SingleBindingOptionRow(
                        title = stringResource(R.string.regex_unbound),
                        subtitle = stringResource(R.string.regex_unbound_option_desc),
                        icon = Icons.Rounded.LinkOff,
                        selected = boundGroupId == null,
                        onSelect = { emit(RegexScriptUiIntent.ClearSingleBinding) },
                        onInspect = null,
                    )

                    selectableGroups.forEach { group ->
                        SingleBindingOptionRow(
                            title = group.displayLabel(state.duplicateGroupNames),
                            subtitle = group.usageText(),
                            icon = Icons.Rounded.Code,
                            selected = boundGroupId == group.id,
                            onSelect = { emit(RegexScriptUiIntent.ToggleGroup(group.id)) },
                            onInspect = { emit(RegexScriptUiIntent.OpenGroup(group.id)) },
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PageOutlinedButton(
                            onClick = {
                                emit(
                                    RegexScriptUiIntent.Manage(
                                        action = GroupAction.Create,
                                        bindAfterConfirm = true,
                                    ),
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.regex_new_group),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        PageOutlinedButton(
                            onClick = { emit(RegexScriptUiIntent.ImportClick) },
                            enabled = !state.transferInProgress,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FileDownload,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.tool_settings_import),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 会话设置页“添加正则组”可检索多选弹窗（对齐 SessionLorebookDialog 风格）。
 *
 * - 隐藏不可手选的全局组；
 * - 整行点击即切换勾选草稿，支持关键词搜索与“全部 / 已选”筛选；
 * - 确认后才将勾选变动写回会话设置草稿。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RegexGroupPickerDialog(
    state: Normal,
    picker: RegexGroupPickerState,
    emit: Emit,
) {
    val allGroups = remember(state.groups) { state.groups.filter { it.id > 0L } }
    val selectedSet = remember(picker.draftIds) { picker.draftIds.toSet() }
    val visibleGroups = remember(allGroups, picker.query, picker.showSelectedOnly, selectedSet) {
        val keyword = picker.query.trim()
        allGroups.filter { group ->
            val matchesSelected = !picker.showSelectedOnly || group.id in selectedSet
            val matchesQuery = keyword.isEmpty() ||
                group.name.contains(keyword, ignoreCase = true) ||
                group.id.toString() == keyword
            matchesSelected && matchesQuery
        }
    }
    val listState = rememberLazyListState()

    AppDialogScaffold(
        onDismissRequest = { emit(RegexScriptUiIntent.DismissDialog) },
        title = stringResource(R.string.regex_add_extra_groups),
        subtitle = stringResource(
            R.string.picker_selected_of_total_count,
            picker.draftIds.size,
            allGroups.size,
        ),
        subtitleMaxLines = 1,
        badgeIcon = Icons.Rounded.Code,
        compactHeader = true,
        confirmText = stringResource(R.string.confirm),
        dismissText = stringResource(R.string.cancel),
        onConfirm = { emit(RegexScriptUiIntent.ConfirmGroupPicker) },
        onDismiss = { emit(RegexScriptUiIntent.DismissDialog) },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .widthIn(max = 560.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (allGroups.isNotEmpty()) {
                RegexSearchBar(
                    query = picker.query,
                    placeholder = stringResource(R.string.regex_search_groups_placeholder),
                    onQueryChange = { text ->
                        emit(RegexScriptUiIntent.ChangeGroupPickerQuery(text))
                    },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AppFilterChip(
                        selected = !picker.showSelectedOnly,
                        onClick = {
                            emit(RegexScriptUiIntent.ToggleGroupPickerSelectedOnly(false))
                        },
                        label = stringResource(R.string.picker_filter_all_count, allGroups.size),
                    )
                    AppFilterChip(
                        selected = picker.showSelectedOnly,
                        onClick = {
                            emit(RegexScriptUiIntent.ToggleGroupPickerSelectedOnly(true))
                        },
                        label = stringResource(
                            R.string.picker_filter_selected_count,
                            picker.draftIds.size,
                        ),
                    )
                }
            }

            when {
                allGroups.isEmpty() -> Text(
                    text = stringResource(R.string.regex_no_custom_groups_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 20.dp),
                )

                visibleGroups.isEmpty() -> Text(
                    text = stringResource(R.string.regex_no_matching_groups),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 20.dp),
                )

                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .draggableLazyListScrollIndicator(listState),
                    contentPadding = PaddingValues(end = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(items = visibleGroups, key = { it.id }) { group ->
                        val checked = group.id in selectedSet
                        AppSurface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    emit(RegexScriptUiIntent.ToggleGroupPickerItem(group.id))
                                },
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(
                                width = if (checked) 1.5.dp else 1.dp,
                                color = if (checked) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                },
                            ),
                            color = if (checked) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.18f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f)
                            },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RpIconBubble(
                                    icon = Icons.Rounded.Code,
                                    size = 34.dp,
                                    iconSize = 18.dp,
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = group.displayLabel(state.duplicateGroupNames),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = group.usageText(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                RpCheckBadge(selected = checked)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 组内顶部共享提示横幅（替代原有裸文字堆叠）。 */
@Composable
internal fun GroupSharedSummaryBanner(
    group: RegexGroupInfo,
    scriptCount: Int,
    emit: Emit,
) {
    if (group.id == 0L) {
        StatusNoticeBanner(
            icon = Icons.Rounded.Public,
            text = stringResource(R.string.regex_global_size, scriptCount),
            isError = false,
        )
        return
    }
    if (group.references == 0) return

    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.40f),
        ),
        border = BorderStroke(
            width = 0.8.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(
                        R.string.regex_references,
                        group.characters,
                        group.presets,
                        group.selections,
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = stringResource(R.string.regex_shared),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PageOutlinedButton(
                onClick = {
                    emit(RegexScriptUiIntent.Manage(action = GroupAction.Copy, group = group))
                },
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.regex_copy_group),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

/**
 * 建组、改名、复制、删除、导入与跨组移动/复制弹窗。
 *
 * - 补齐语义徽标、配色风格与合理垂直间距；
 * - 导入预检改用结构化胶囊展示，目标组改用清晰的纵向单选卡片列表。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GroupFormDialog(page: Normal, form: GroupForm, emit: Emit) {
    val (titleRes, badgeIcon, badgeTone) = when (form.action) {
        GroupAction.Create -> Triple(
            R.string.regex_new_group,
            Icons.Rounded.Add,
            DialogBadgeTone.Primary,
        )

        GroupAction.Rename -> Triple(
            R.string.rename,
            Icons.Rounded.Edit,
            DialogBadgeTone.Primary,
        )

        GroupAction.Move -> Triple(
            R.string.regex_move,
            Icons.AutoMirrored.Rounded.DriveFileMove,
            DialogBadgeTone.Primary,
        )

        GroupAction.Copy, GroupAction.CopyEntries -> Triple(
            R.string.copy,
            Icons.Rounded.ContentCopy,
            DialogBadgeTone.Primary,
        )

        GroupAction.Delete -> Triple(
            R.string.delete,
            Icons.Rounded.DeleteOutline,
            DialogBadgeTone.Danger,
        )

        GroupAction.Import -> Triple(
            R.string.tool_settings_import,
            Icons.Rounded.FileDownload,
            DialogBadgeTone.Primary,
        )
    }
    val transfer = form.action == GroupAction.Move || form.action == GroupAction.CopyEntries
    val importing = form.action == GroupAction.Import
    val deleting = form.action == GroupAction.Delete
    val nameRequired = !transfer && !deleting && form.destination == null

    AppDialogScaffold(
        title = stringResource(titleRes),
        badgeIcon = badgeIcon,
        badgeTone = badgeTone,
        compactHeader = transfer || importing,
        onDismissRequest = { emit(RegexScriptUiIntent.DismissDialog) },
        confirmText = stringResource(if (deleting) R.string.delete else R.string.confirm),
        confirmEnabled = (!nameRequired || form.name.isNotBlank()) &&
            (!transfer || form.destination != null),
        confirmIsDestructive = deleting,
        scrollableContent = true,
        onConfirm = { emit(RegexScriptUiIntent.ConfirmGroup) },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (deleting && form.group != null) {
                AppSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.22f),
                    border = BorderStroke(
                        width = 0.8.dp,
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.30f),
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = form.group.displayLabel(page.duplicateGroupNames),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = form.group.usageText(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (form.group.references > 0) {
                            Text(
                                text = stringResource(
                                    R.string.regex_references,
                                    form.group.characters,
                                    form.group.presets,
                                    form.group.selections,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            if (importing && form.stats != null) {
                ImportStatsSummaryCard(stats = form.stats)
            }

            if (transfer || importing) {
                Text(
                    text = stringResource(R.string.regex_choose_destination),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    fun select(id: Long?) =
                        emit(RegexScriptUiIntent.ChangeGroupForm(form.copy(destination = id)))

                    if (importing) {
                        DestinationOptionRow(
                            label = stringResource(R.string.regex_new_group),
                            subtitle = stringResource(R.string.regex_import_new_group_desc),
                            selected = form.destination == null,
                            onClick = { select(null) },
                        )
                    }
                    page.groups.forEach { group ->
                        if (!transfer || page.group?.id != group.id) {
                            DestinationOptionRow(
                                label = group.displayLabel(page.duplicateGroupNames),
                                subtitle = group.usageText(),
                                selected = form.destination == group.id,
                                onClick = { select(group.id) },
                            )
                        }
                    }
                }
            }

            if (form.destination == 0L) {
                StatusNoticeBanner(
                    icon = Icons.Rounded.WarningAmber,
                    text = stringResource(R.string.regex_global_warning),
                    isError = true,
                )
            }

            if (nameRequired) {
                PageOutlinedTextField(
                    value = form.name,
                    onValueChange = { text ->
                        emit(RegexScriptUiIntent.ChangeGroupForm(form.copy(name = text)))
                    },
                    label = { Text(stringResource(R.string.name)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .generalContentBackground(RoundedCornerShape(12.dp), hasLabel = true),
                )
            }
        }
    }
}

/** 统一风格搜索输入框（带放大镜与一键清空）。 */
@Composable
internal fun RegexSearchBar(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    PageOutlinedTextField(
        modifier = modifier
            .fillMaxWidth()
            .generalContentBackground(RoundedCornerShape(14.dp)),
        value = query,
        onValueChange = onQueryChange,
        placeholder = {
            Text(
                text = placeholder,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.clear_search),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
    )
}

@Composable
internal fun StatusNoticeBanner(
    icon: ImageVector,
    text: String,
    isError: Boolean,
) {
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.28f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.50f)
    }
    val tintColor = if (isError) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = BorderStroke(
            width = 0.6.dp,
            color = tintColor.copy(alpha = 0.25f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tintColor,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun AutoSourceRow(
    step: Int?,
    icon: ImageVector,
    sourceLabel: String,
    groupName: String,
    detail: String,
    muted: Boolean = false,
    onClick: (() -> Unit)?,
) {
    AppSurface(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (muted) 0.24f else 0.45f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (step != null) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .background(
                            color = if (muted) {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            },
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = step.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (muted) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
            } else {
                Spacer(modifier = Modifier.width(32.dp))
            }

            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (muted) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = sourceLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = groupName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (muted) FontWeight.Normal else FontWeight.SemiBold,
                        color = if (muted) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (detail.isNotBlank()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (onClick != null) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun CharacterAutoSourceRow(
    step: Int?,
    actor: RegexBinding,
    group: RegexGroupInfo?,
    duplicateNames: Set<String>,
    isGroupChat: Boolean,
    onClick: (() -> Unit)?,
) {
    AppSurface(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(
            alpha = if (actor.authorized) 0.45f else 0.25f,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (step != null) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .background(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = step.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
            } else {
                Spacer(modifier = Modifier.width(32.dp))
            }
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = null,
                tint = if (actor.authorized) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                },
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = actor.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val groupLabel = group?.displayLabel(duplicateNames) ?: "#${actor.groupId}"
                Text(
                    text = if (isGroupChat) {
                        "$groupLabel · ${stringResource(R.string.regex_group_speaker_only)}"
                    } else {
                        groupLabel
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            AppSurface(
                shape = RoundedCornerShape(8.dp),
                color = if (actor.authorized) {
                    AccentEmeraldColor.copy(alpha = 0.16f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
                },
            ) {
                Text(
                    text = stringResource(
                        if (actor.authorized) R.string.regex_authorized else R.string.regex_unauthorized,
                    ),
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (actor.authorized) {
                        AccentEmeraldColor
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

/** 会话设置页中单个已手选附加组卡片：顺序角标、调序按钮与关闭移除按钮（不使用垃圾桶）。 */
@Composable
private fun ChosenExtraGroupRow(
    order: Int,
    title: String,
    subtitle: String,
    duplicatedWithAuto: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onOpen: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
) {
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 8.dp, end = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .background(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = order.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onOpen),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (duplicatedWithAuto) {
                    RpTagPill(text = stringResource(R.string.regex_deduplicated_hint))
                }
            }
            if (canMoveUp || canMoveDown) {
                IconButton(
                    onClick = onMoveUp,
                    enabled = canMoveUp,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowUpward,
                        contentDescription = stringResource(R.string.move_up),
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(
                    onClick = onMoveDown,
                    enabled = canMoveDown,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowDownward,
                        contentDescription = stringResource(R.string.move_down),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.picker_remove_selection),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** 角色/预设单选绑定行：整行点击单选，右侧独立热区用于进入查看或编辑规则。 */
@Composable
private fun SingleBindingOptionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    onSelect: () -> Unit,
    onInspect: (() -> Unit)?,
) {
    AppSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            },
        ),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.20f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.26f)
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, top = 8.dp, end = 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onInspect != null) {
                IconButton(onClick = onInspect) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.regex_edit_rules),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImportStatsSummaryCard(stats: RegexImportStats) {
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.40f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.regex_import_preview_title, stats.totalValidCount),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (stats.enabledCount > 0) {
                    RpTagPill(text = "${stringResource(R.string.enabled)} ${stats.enabledCount}")
                }
                if (stats.disabledCount > 0) {
                    RpMetaPill(text = "${stringResource(R.string.disabled)} ${stats.disabledCount}")
                }
                if (stats.macroCount > 0) {
                    RpMetaPill(
                        text = "${stringResource(R.string.regex_find_macro_mode)} ${stats.macroCount}",
                    )
                }
                if (stats.inactiveCount > 0) {
                    RpMetaPill(
                        text = "${stringResource(R.string.regex_inactive)} ${stats.inactiveCount}",
                    )
                }
                if (stats.invalidPatternCount > 0) {
                    RpMetaPill(
                        text = "${stringResource(R.string.regex_pattern_invalid)} ${stats.invalidPatternCount}",
                    )
                }
                if (stats.invalidEntryCount > 0) {
                    RpMetaPill(
                        text = "${stringResource(R.string.regex_invalid)} ${stats.invalidEntryCount}",
                    )
                }
            }
        }
    }
}

@Composable
private fun DestinationOptionRow(
    label: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    AppSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            },
        ),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.24f)
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
