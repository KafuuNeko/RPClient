package me.kafuuneko.rpclient.feature.regexscript.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.CodeOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.ToggleOn
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.regexscript.presentation.GroupAction
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptDialogState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptFilter
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiIntent
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiState
import me.kafuuneko.rpclient.libs.regex.RegexExecutionMode
import me.kafuuneko.rpclient.libs.regex.RegexGroupInfo
import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.hasUnsupportedHtmlMarkup
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog
import me.kafuuneko.rpclient.ui.theme.AccentIndigoColor
import me.kafuuneko.rpclient.ui.theme.AccentSkyColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.BatchSelectionActions
import me.kafuuneko.rpclient.ui.widgets.BatchSelectionIndicator
import me.kafuuneko.rpclient.ui.widgets.DraggableItem
import me.kafuuneko.rpclient.ui.widgets.PageLinearProgressIndicator
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpSectionHeader
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpSettingsSwitchTile
import me.kafuuneko.rpclient.ui.widgets.dragContainer
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor
import me.kafuuneko.rpclient.ui.widgets.pageInteractivePillBorder
import me.kafuuneko.rpclient.ui.widgets.pageInteractivePillColor
import me.kafuuneko.rpclient.ui.widgets.rememberLazyListDragDropState
import me.kafuuneko.rpclient.ui.widgets.PageButton as Button
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton as OutlinedButton
import me.kafuuneko.rpclient.ui.widgets.PageSwitch as Switch

/** Regex 模块统一 Compose 路由入口，按当前子页面角色分发渲染。 */
@Composable
fun RegexScriptLayout(
    uiState: RegexScriptUiState,
    emitIntent: (RegexScriptUiIntent) -> Unit = {},
) {
    BackHandler(
        enabled = uiState is RegexScriptUiState.Normal,
        onBack = { emitIntent(RegexScriptUiIntent.Back) },
    )
    when (uiState) {
        RegexScriptUiState.None -> Unit
        is RegexScriptUiState.Finished -> RegexScriptLayout(uiState.previous) {}
        is RegexScriptUiState.Normal -> {
            // 按职责拆离四个页面视图：全屏脚本编辑、组内脚本管理、宿主绑定/生效链、全局资产库。
            when {
                uiState.editor != null -> RegexScriptEditorScreen(
                    editor = uiState.editor,
                    emit = emitIntent,
                )

                uiState.group != null -> key(uiState.group.id) {
                    RegexGroupScriptsScreen(state = uiState, emitIntent = emitIntent)
                }

                uiState.isSingleBinding -> RegexSingleBindingScreen(
                    state = uiState,
                    emit = emitIntent,
                )

                uiState.isSessionSettings -> RegexSessionSettingsScreen(
                    state = uiState,
                    emit = emitIntent,
                )

                else -> RegexGroupLibraryScreen(state = uiState, emitIntent = emitIntent)
            }
            uiState.debugger?.let { debugger ->
                RegexDebuggerDialog(
                    state = uiState,
                    debugger = debugger,
                    emit = emitIntent,
                )
            }
            DialogSwitch(page = uiState, emitIntent = emitIntent)
        }
    }
}

/** 全局正则组资产库管理页（首页入口）。 */
@Composable
private fun RegexGroupLibraryScreen(
    state: RegexScriptUiState.Normal,
    emitIntent: (RegexScriptUiIntent) -> Unit,
) {
    // 全局组独立置顶，普通组的排序边界使用未筛选的完整列表。
    val globalGroup = state.groups.firstOrNull { it.id == 0L }
    val normalGroups = remember(state.visibleGroups) {
        state.visibleGroups.filter { it.id > 0L }
    }
    val allNormalIds = remember(state.groups) {
        state.groups.filter { it.id > 0L }.map { it.id }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor()),
    ) {
        AppTopBar(
            title = stringResource(R.string.regex_groups),
            onBack = { emitIntent(RegexScriptUiIntent.Back) },
            actions = {
                IconButton(
                    onClick = { emitIntent(RegexScriptUiIntent.ImportClick) },
                    enabled = !state.transferInProgress,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FileDownload,
                        contentDescription = stringResource(R.string.tool_settings_import),
                    )
                }
                IconButton(
                    onClick = { emitIntent(RegexScriptUiIntent.Manage(GroupAction.Create)) },
                    enabled = !state.transferInProgress,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.regex_new_group),
                    )
                }
            },
        )
        if (state.transferInProgress) {
            PageLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        // 设置入口与分组使用稳定的列表键，搜索时不改变各区域身份。
        RpLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    insets = WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            groupLibraryHeader(
                state = state,
                globalGroup = globalGroup,
                showSearch = allNormalIds.isNotEmpty(),
                emitIntent = emitIntent,
            )
            customGroupItems(
                state = state,
                normalGroups = normalGroups,
                allNormalIds = allNormalIds,
                emitIntent = emitIntent,
            )
        }
    }
}

/** 在自建组之前固定展示全局设置与搜索入口。 */
private fun LazyListScope.groupLibraryHeader(
    state: RegexScriptUiState.Normal,
    globalGroup: RegexGroupInfo?,
    showSearch: Boolean,
    emitIntent: (RegexScriptUiIntent) -> Unit,
) {
    item(key = "stream_setting") {
        RpSettingsGroup {
            RpSettingsSwitchTile(
                title = stringResource(R.string.regex_stream_title),
                subtitle = stringResource(R.string.regex_stream_subtitle),
                icon = Icons.Rounded.Bolt,
                iconColor = AccentSkyColor,
                iconContainerColor = AccentSkyColor.copy(alpha = 0.14f),
                checked = state.enabled,
                onCheckedChange = { enabled ->
                    emitIntent(RegexScriptUiIntent.SetEnabled(enabled))
                },
            )
        }
    }

    // 全局组不参与下方的自建组搜索和排序。
    if (globalGroup != null) {
        item(key = "global_group_hero") {
            GlobalGroupHeroCard(
                group = globalGroup,
                onClick = { emitIntent(RegexScriptUiIntent.OpenGroup(0L)) },
            )
        }
    }

    item(key = "library_header") {
        RpSectionHeader(
            title = stringResource(R.string.regex_custom_groups_title),
            action = stringResource(R.string.create),
            onAction = { emitIntent(RegexScriptUiIntent.Manage(GroupAction.Create)) },
        )
    }

    // 根据完整列表决定是否保留搜索入口，零匹配时用户仍能清空查询。
    if (showSearch) {
        item(key = "library_search") {
            RegexSearchBar(
                query = state.query,
                placeholder = stringResource(R.string.regex_search_groups_placeholder),
                onQueryChange = { text -> emitIntent(RegexScriptUiIntent.Search(text)) },
            )
        }
    }
}

/** 按组主键展示筛选结果与可用的排序操作。 */
private fun LazyListScope.customGroupItems(
    state: RegexScriptUiState.Normal,
    normalGroups: List<RegexGroupInfo>,
    allNormalIds: List<Long>,
    emitIntent: (RegexScriptUiIntent) -> Unit,
) {
    // 区分从未创建普通组和搜索无匹配，避免误导用户重复创建。
    if (allNormalIds.isEmpty()) {
        item(key = "empty_groups") {
            EmptyCustomGroupsCard(
                transferInProgress = state.transferInProgress,
                emitIntent = emitIntent,
            )
        }
    } else if (normalGroups.isEmpty()) {
        item(key = "empty_search") {
            Text(
                text = stringResource(R.string.regex_no_matching_groups),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 20.dp),
            )
        }
    } else {
        items(items = normalGroups, key = { "group-${it.id}" }) { group ->
            // 搜索结果缺少完整相邻关系，只有无筛选时才允许调整顺序。
            val canReorder = state.query.isBlank() && allNormalIds.size > 1
            LibraryGroupCard(
                group = group,
                duplicateNames = state.duplicateGroupNames,
                canMoveUp = canReorder && group.id != allNormalIds.first(),
                canMoveDown = canReorder && group.id != allNormalIds.last(),
                emitIntent = emitIntent,
            )
        }
    }
}

/** 置顶的全局规则组卡片，与普通组视觉层级明确区分。 */
@Composable
private fun GlobalGroupHeroCard(
    group: RegexGroupInfo,
    onClick: () -> Unit,
) {
    // 全局组只提供编辑入口，不参与普通组的排序和删除。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RpIconBubble(
                icon = Icons.Rounded.Public,
                size = 42.dp,
                iconSize = 22.dp,
                contentColor = AccentIndigoColor,
                containerColor = AccentIndigoColor.copy(alpha = 0.14f),
            )
            Spacer(modifier = Modifier.width(12.dp))
            // 标题与覆盖范围说明放在同一信息区，保留右侧跳转空间。
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.regex_scope_global),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = group.usageText(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = stringResource(R.string.regex_script_title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 紧凑的普通正则组卡片，使用溢出菜单收起改名/复制/排序/删除操作。 */
@Composable
private fun LibraryGroupCard(
    group: RegexGroupInfo,
    duplicateNames: Set<String>,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    emitIntent: (RegexScriptUiIntent) -> Unit,
) {
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = { emitIntent(RegexScriptUiIntent.OpenGroup(group.id)) },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 0.8.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 12.dp, end = 6.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RpIconBubble(
                icon = Icons.Rounded.Code,
                size = 38.dp,
                iconSize = 20.dp,
            )
            Spacer(modifier = Modifier.width(12.dp))
            // 同名组需要附带本地标识，便于辨认正在操作的对象。
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = group.displayLabel(duplicateNames),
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
            GroupActionsMenu(
                group = group,
                canMoveUp = canMoveUp,
                canMoveDown = canMoveDown,
                emitIntent = emitIntent,
            )
        }
    }
}

/** 显示当前组可用的排序与管理操作。 */
@Composable
private fun GroupActionsMenu(
    group: RegexGroupInfo,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    emitIntent: (RegexScriptUiIntent) -> Unit
) {
    // 菜单展开状态只属于当前卡片，实际变更交给页面处理。
    var menuExpanded by remember { mutableStateOf(false) }
    fun select(intent: RegexScriptUiIntent) {
        menuExpanded = false
        emitIntent(intent)
    }
    Box {
        IconButton(onClick = { menuExpanded = true }) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = stringResource(R.string.more),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // 按当前可移动方向提供排序动作，操作后收起菜单。
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            if (canMoveUp) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.move_up)) },
                    leadingIcon = {
                        Icon(Icons.Rounded.ArrowUpward, contentDescription = null)
                    },
                    onClick = { select(RegexScriptUiIntent.ShiftGroup(group.id, -1)) },
                )
            }
            if (canMoveDown) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.move_down)) },
                    leadingIcon = {
                        Icon(Icons.Rounded.ArrowDownward, contentDescription = null)
                    },
                    onClick = { select(RegexScriptUiIntent.ShiftGroup(group.id, 1)) },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.rename)) },
                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                onClick = { select(RegexScriptUiIntent.Manage(GroupAction.Rename, group)) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.copy)) },
                leadingIcon = {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                },
                onClick = { select(RegexScriptUiIntent.Manage(GroupAction.Copy, group)) },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = {
                    Text(
                        text = stringResource(R.string.delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                onClick = { select(RegexScriptUiIntent.Manage(GroupAction.Delete, group)) },
            )
        }
    }
}

/** 在尚未创建自建组时提供创建和导入入口。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyCustomGroupsCard(
    transferInProgress: Boolean,
    emitIntent: (RegexScriptUiIntent) -> Unit,
) {
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
        ),
        border = BorderStroke(
            width = 0.8.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        ),
    ) {
        // 空态说明只针对自建组，全局组仍在上方单独展示。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RpIconBubble(
                icon = Icons.Rounded.Code,
                size = 48.dp,
                iconSize = 24.dp,
            )
            Text(
                text = stringResource(R.string.regex_empty_groups_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.regex_no_custom_groups_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // 创建和导入入口在小屏下可换行，文件传输期间复用忙碌状态。
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { emitIntent(RegexScriptUiIntent.Manage(GroupAction.Create)) },
                    enabled = !transferInProgress,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.regex_new_group))
                }
                OutlinedButton(
                    onClick = { emitIntent(RegexScriptUiIntent.ImportClick) },
                    enabled = !transferInProgress,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FileDownload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.tool_settings_import))
                }
            }
        }
    }
}

/**
 * 单个正则组内的脚本列表管理页。
 *
 * - 常态卡片仅展示拖拽手柄、启停开关与预览，不常驻复选框；
 * - 长按任意脚本或点击顶栏批量按钮进入多选态，支持全选、批量启停、移动、复制、导出与删除；
 * - 移除了底部的巨型测试卡片，改为顶栏按需唤起独立链路调试器。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RegexGroupScriptsScreen(
    state: RegexScriptUiState.Normal,
    emitIntent: (RegexScriptUiIntent) -> Unit,
) {
    val group = state.group ?: return
    val selectionMode = state.isScriptSelectionActive
    val allVisibleSelected = state.visibleScripts.isNotEmpty() &&
        state.visibleScripts.all { it.rowId in state.selected }
    val listState = rememberLazyListState()
    val scriptKeys = remember(state.visibleScripts, state.canDragScripts) {
        if (state.canDragScripts) {
            state.visibleScripts.map { it.rowId }.toSet()
        } else {
            emptySet()
        }
    }
    val dragDropState = rememberLazyListDragDropState(
        lazyListState = listState,
        isItemDraggable = { key -> key in scriptKeys },
        onMove = { fromKey, toKey ->
            val fromIndex = state.scripts.indexOfFirst { it.rowId == fromKey }
            val toIndex = state.scripts.indexOfFirst { it.rowId == toKey }
            if (fromIndex >= 0 && toIndex >= 0 && fromIndex != toIndex) {
                emitIntent(RegexScriptUiIntent.ReorderScript(fromIndex, toIndex))
            }
        },
        onDragEnd = { emitIntent(RegexScriptUiIntent.CommitScriptOrder) },
    )
    var topMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor()),
    ) {
        AppTopBar(
            title = if (selectionMode) {
                stringResource(R.string.selected_count, state.selected.size)
            } else {
                group.displayLabel(state.duplicateGroupNames)
            },
            onBack = {
                if (selectionMode) {
                    emitIntent(RegexScriptUiIntent.ClearScriptSelection)
                } else {
                    emitIntent(RegexScriptUiIntent.Back)
                }
            },
            actions = {
                if (selectionMode) {
                    BatchSelectionActions(
                        allSelected = allVisibleSelected,
                        canSelectAll = state.visibleScripts.isNotEmpty(),
                        enabled = !state.transferInProgress,
                        canDelete = state.selected.isNotEmpty(),
                        onToggleAll = { emitIntent(RegexScriptUiIntent.ToggleSelectAllScripts) },
                        onDelete = { emitIntent(RegexScriptUiIntent.BatchDeleteScriptsClick) },
                        exportDescription = stringResource(R.string.tool_settings_export),
                        onExport = if (state.selected.isNotEmpty()) {
                            { emitIntent(RegexScriptUiIntent.ExportClick) }
                        } else {
                            null
                        },
                    )
                } else {
                    IconButton(
                        onClick = { emitIntent(RegexScriptUiIntent.OpenDebugger) },
                        enabled = !state.transferInProgress,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Science,
                            contentDescription = stringResource(R.string.regex_debugger_title),
                        )
                    }
                    IconButton(
                        onClick = { emitIntent(RegexScriptUiIntent.CreateScript) },
                        enabled = !state.transferInProgress,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.regex_create),
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { topMenuExpanded = true },
                            enabled = !state.transferInProgress,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.more),
                            )
                        }
                        DropdownMenu(
                            expanded = topMenuExpanded,
                            onDismissRequest = { topMenuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.tool_settings_import)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.FileDownload, contentDescription = null)
                                },
                                onClick = {
                                    topMenuExpanded = false
                                    emitIntent(RegexScriptUiIntent.ImportClick)
                                },
                            )
                            if (state.scripts.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.tool_settings_export)) },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.FileUpload, contentDescription = null)
                                    },
                                    onClick = {
                                        topMenuExpanded = false
                                        emitIntent(RegexScriptUiIntent.ExportClick)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.regex_batch_manage)) },
                                    leadingIcon = {
                                        Icon(Icons.Rounded.Checklist, contentDescription = null)
                                    },
                                    onClick = {
                                        topMenuExpanded = false
                                        emitIntent(RegexScriptUiIntent.EnterScriptSelectionMode)
                                    },
                                )
                            }
                        }
                    }
                }
            },
        )
        if (state.transferInProgress) {
            PageLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        // 批量选择态在顶栏下方展示清晰的跨组移动/复制/启停工具条。
        if (selectionMode && state.selected.isNotEmpty()) {
            AppSurface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surface,
            ) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        onClick = { emitIntent(RegexScriptUiIntent.BatchToggleScriptsEnabled) },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ToggleOn,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.regex_batch_toggle_enabled),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    OutlinedButton(
                        onClick = { emitIntent(RegexScriptUiIntent.Manage(GroupAction.Move)) },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.DriveFileMove,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.regex_move),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            emitIntent(RegexScriptUiIntent.Manage(GroupAction.CopyEntries))
                        },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.copy),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
        }

        RpLazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(
                    insets = WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                )
                .dragContainer(dragDropState),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = 12.dp,
                end = 16.dp,
                bottom = 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "group_banner") {
                GroupSharedSummaryBanner(
                    group = group,
                    scriptCount = state.scripts.size,
                    emit = emitIntent,
                )
            }

            if (state.scripts.isNotEmpty()) {
                item(key = "script_search_filter") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RegexSearchBar(
                            query = state.scriptQuery,
                            placeholder = stringResource(R.string.regex_search_scripts_placeholder),
                            onQueryChange = { text ->
                                emitIntent(RegexScriptUiIntent.ChangeScriptQuery(text))
                            },
                        )
                        val enabledCount = remember(state.scripts) {
                            state.scripts.count { !it.disabled }
                        }
                        val disabledCount = state.scripts.size - enabledCount
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AppFilterChip(
                                selected = state.scriptFilter == RegexScriptFilter.All,
                                onClick = {
                                    emitIntent(
                                        RegexScriptUiIntent.SelectScriptFilter(RegexScriptFilter.All),
                                    )
                                },
                                label = stringResource(
                                    R.string.picker_filter_all_count,
                                    state.scripts.size,
                                ),
                            )
                            AppFilterChip(
                                selected = state.scriptFilter == RegexScriptFilter.Enabled,
                                onClick = {
                                    emitIntent(
                                        RegexScriptUiIntent.SelectScriptFilter(
                                            RegexScriptFilter.Enabled,
                                        ),
                                    )
                                },
                                label = "${stringResource(R.string.enabled)} ($enabledCount)",
                            )
                            AppFilterChip(
                                selected = state.scriptFilter == RegexScriptFilter.Disabled,
                                onClick = {
                                    emitIntent(
                                        RegexScriptUiIntent.SelectScriptFilter(
                                            RegexScriptFilter.Disabled,
                                        ),
                                    )
                                },
                                label = "${stringResource(R.string.disabled)} ($disabledCount)",
                            )
                        }
                    }
                }
            }

            if (state.scripts.isEmpty()) {
                item(key = "empty_scripts") {
                    EmptyScriptsCard(
                        transferInProgress = state.transferInProgress,
                        emitIntent = emitIntent,
                    )
                }
            } else if (state.visibleScripts.isEmpty()) {
                item(key = "no_matching_scripts") {
                    Text(
                        text = stringResource(R.string.regex_no_matching_scripts),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp),
                    )
                }
            } else {
                items(items = state.visibleScripts, key = { it.rowId }) { script ->
                    DraggableItem(
                        dragDropState = dragDropState,
                        key = script.rowId,
                    ) { isDragging ->
                        ScriptCard(
                            script = script,
                            selectionMode = selectionMode,
                            selected = script.rowId in state.selected,
                            canDrag = state.canDragScripts,
                            isDragging = isDragging,
                            emitIntent = emitIntent,
                        )
                    }
                }
            }
        }
    }
}

/** 统一高对比度筛选胶囊，兼顾实色与透明壁纸可见度并消除默认触控留白撑大的行距。 */
@Composable
internal fun AppFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: CornerBasedShape = RoundedCornerShape(10.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
    role: Role = Role.Button,
) {
    // 停用样式优先于选中样式，同时保留选择标记。
    val containerBase = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.22f)
        selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }
    val borderBase = when {
        !enabled -> MaterialTheme.colorScheme.outline.copy(alpha = 0.26f)
        selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.42f)
    }
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f)
    }
    // 按控件角色选择交互语义，保持辅助功能读出的状态与界面一致。
    val interactionModifier = if (role == Role.Checkbox) {
        Modifier.toggleable(
            value = selected,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = { onClick() },
        )
    } else {
        Modifier
            .clickable(enabled = enabled, role = role, onClick = onClick)
            .semantics { this.selected = selected }
    }
    Surface(
        modifier = modifier,
        shape = shape,
        color = pageInteractivePillColor(
            color = containerBase,
            minAlpha = if (enabled) 0.20f else 0.10f,
        ),
        border = pageInteractivePillBorder(
            color = borderBase,
            width = if (selected && enabled) 1.dp else 0.5.dp,
            minAlpha = if (selected && enabled) 0.38f else if (enabled) 0.18f else 0.08f,
        ),
    ) {
        Row(
            modifier = interactionModifier.padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            // 选中时补充图形标记，避免仅通过颜色区分。
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** 组内无脚本时提供主次分明的导入与新建入口。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyScriptsCard(
    transferInProgress: Boolean,
    emitIntent: (RegexScriptUiIntent) -> Unit,
) {
    AppCard(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
    ) {
        // 组已存在但没有条目时，保留当前组上下文。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 32.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.CodeOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(44.dp),
            )
            Text(
                text = stringResource(R.string.regex_no_scripts),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(2.dp))
            // 允许从文件导入或手动创建，文件操作期间按传输状态限制交互。
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { emitIntent(RegexScriptUiIntent.ImportClick) },
                    enabled = !transferInProgress,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FileDownload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.tool_settings_import))
                }
                OutlinedButton(
                    onClick = { emitIntent(RegexScriptUiIntent.CreateScript) },
                    enabled = !transferInProgress,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.regex_create))
                }
            }
        }
    }
}

/** 单条脚本摘要卡片：常态仅展示启停开关，多选态切换为复选标记避免控件打架。 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ScriptCard(
    script: RegexScript,
    selectionMode: Boolean,
    selected: Boolean,
    canDrag: Boolean,
    isDragging: Boolean = false,
    emitIntent: (RegexScriptUiIntent) -> Unit,
) {
    val cardAlpha = if (script.disabled && !selectionMode) 0.62f else 1.0f
    val borderColor = when {
        isDragging || selected -> MaterialTheme.colorScheme.primary
        !script.disabled -> MaterialTheme.colorScheme.outlineVariant
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
    }

    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                alpha = cardAlpha
                scaleX = if (isDragging) 1.02f else 1.0f
                scaleY = if (isDragging) 1.02f else 1.0f
            }
            .combinedClickable(
                onClick = {
                    if (selectionMode) {
                        emitIntent(RegexScriptUiIntent.ToggleScriptSelection(script.rowId))
                    } else {
                        emitIntent(RegexScriptUiIntent.EditScript(script.rowId))
                    }
                },
                onLongClick = {
                    if (!selectionMode && !canDrag) {
                        emitIntent(RegexScriptUiIntent.ToggleScriptSelection(script.rowId))
                    }
                },
            ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isDragging) 8.dp else 0.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.16f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        border = BorderStroke(
            width = if (isDragging || selected) 1.5.dp else 1.dp,
            color = borderColor,
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (canDrag) {
                    Icon(
                        imageVector = Icons.Rounded.DragHandle,
                        contentDescription = stringResource(R.string.story_drag_handle),
                        tint = if (isDragging) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        },
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = script.scriptName.ifBlank { stringResource(R.string.regex_unnamed) },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                if (selectionMode) {
                    BatchSelectionIndicator(selected = selected)
                } else {
                    Switch(
                        checked = !script.disabled,
                        onCheckedChange = {
                            emitIntent(RegexScriptUiIntent.ToggleScriptEnabled(script.rowId))
                        },
                    )
                }
            }

            // 作用位置与执行阶段胶囊并列展示，方便扫视触发时机。
            val matchedPlacements = RegexPlacement.entries.filter { it.value in script.placement }
            if (matchedPlacements.none { it.value > 0 }) {
                Text(
                    text = "${stringResource(R.string.regex_inactive)} · ${
                        stringResource(R.string.regex_placements)
                    }",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                matchedPlacements.forEach { placement ->
                    AppSurface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ) {
                        Text(
                            text = placement.label(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                val modeBadgeRes = when {
                    script.markdownOnly && script.promptOnly -> R.string.regex_both
                    script.markdownOnly -> R.string.regex_markdown_only
                    script.promptOnly -> R.string.regex_prompt_only
                    else -> R.string.regex_source
                }
                AppSurface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Text(
                        text = stringResource(modeBadgeRes),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            if (script.hasUnsupportedHtmlMarkup()) {
                AppSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.50f),
                    border = BorderStroke(
                        width = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = stringResource(R.string.regex_html_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 正则表达式与替换模板等宽预览框。
            AppSurface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = script.findRegex,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (script.replaceString.isNotEmpty()) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "➜ ",
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = script.replaceString,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            if (!selectionMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { emitIntent(RegexScriptUiIntent.EditScript(script.rowId)) },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = stringResource(R.string.edit),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = { emitIntent(RegexScriptUiIntent.CopyScript(script.rowId)) },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.copy),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = {
                            emitIntent(RegexScriptUiIntent.DeleteScriptClick(script.rowId))
                        },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = stringResource(R.string.delete),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

/** 统一分发页面所有互斥业务弹窗。 */
@Composable
private fun DialogSwitch(
    page: RegexScriptUiState.Normal,
    emitIntent: (RegexScriptUiIntent) -> Unit,
) {
    when (val dialogState = page.dialogState) {
        RegexScriptDialogState.None -> Unit

        is RegexScriptDialogState.GroupForm -> GroupFormDialog(
            page = page,
            form = dialogState,
            emit = emitIntent,
        )

        is RegexScriptDialogState.GroupPicker -> RegexGroupPickerDialog(
            state = page,
            picker = dialogState.picker,
            emit = emitIntent,
        )

        is RegexScriptDialogState.DeleteConfirm -> AppDangerDialog(
            onDismissRequest = { emitIntent(RegexScriptUiIntent.DismissDialog) },
            title = stringResource(R.string.regex_delete_title),
            message = dialogState.scriptName,
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { emitIntent(RegexScriptUiIntent.ConfirmDeleteScript) },
        )

        is RegexScriptDialogState.BatchDeleteConfirm -> AppDangerDialog(
            onDismissRequest = { emitIntent(RegexScriptUiIntent.DismissDialog) },
            title = stringResource(R.string.delete_selected_items_title),
            message = pluralStringResource(
                id = R.plurals.regex_batch_delete_message,
                count = dialogState.count,
                dialogState.count,
            ),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { emitIntent(RegexScriptUiIntent.ConfirmBatchDeleteScripts) },
        )

        RegexScriptDialogState.DiscardEditorConfirm -> AppDangerDialog(
            onDismissRequest = { emitIntent(RegexScriptUiIntent.DismissDialog) },
            title = stringResource(R.string.unsaved_changes_title),
            message = stringResource(R.string.unsaved_changes_message),
            confirmText = stringResource(R.string.discard_changes),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { emitIntent(RegexScriptUiIntent.ConfirmDiscardEditor) },
        )

        RegexScriptDialogState.DiscardSettingsConfirm -> AppDangerDialog(
            onDismissRequest = { emitIntent(RegexScriptUiIntent.DismissDialog) },
            title = stringResource(R.string.unsaved_changes_title),
            message = stringResource(R.string.unsaved_changes_message),
            confirmText = stringResource(R.string.discard_changes),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { emitIntent(RegexScriptUiIntent.ConfirmDiscardSettings) },
        )

        RegexScriptDialogState.TemplatePicker -> RegexTemplatePickerDialog(
            onSelect = { template -> emitIntent(RegexScriptUiIntent.ApplyTemplate(template)) },
            onDismissRequest = { emitIntent(RegexScriptUiIntent.DismissDialog) },
        )
    }
}

@Composable
internal fun RegexPlacement.label(): String = when (this) {
    RegexPlacement.MarkdownDisplay -> stringResource(R.string.regex_placement_display)
    RegexPlacement.UserInput -> stringResource(R.string.regex_placement_user)
    RegexPlacement.AiResponse -> stringResource(R.string.regex_placement_ai)
    RegexPlacement.SlashCommand -> stringResource(R.string.regex_placement_slash)
    RegexPlacement.WorldInfo -> stringResource(R.string.regex_placement_world_info)
    RegexPlacement.Reasoning -> stringResource(R.string.regex_placement_reasoning)
}

@Composable
internal fun RegexExecutionMode.label(): String = stringResource(
    when (this) {
        RegexExecutionMode.Source -> R.string.regex_source
        RegexExecutionMode.Markdown -> R.string.regex_markdown_only
        RegexExecutionMode.Prompt -> R.string.regex_prompt_only
    },
)

@Preview(showBackground = true)
@Composable
private fun RegexScriptLayoutPreview() {
    AppTheme(dynamicColor = false) {
        val sampleScripts = listOf(
            RegexScript(
                rowId = 1L,
                id = "1",
                scriptName = "Hide tags",
                findRegex = "/<tag>.*?<\\/tag>/gis",
                replaceString = "",
                placement = listOf(RegexPlacement.AiResponse.value),
                markdownOnly = true,
            ),
        )
        RegexScriptLayout(
            uiState = RegexScriptUiState.Normal(
                group = RegexGroupInfo(id = 0L, name = "", revision = 0L, size = 1),
                scripts = sampleScripts,
                visibleScripts = sampleScripts,
            ),
        )
    }
}
