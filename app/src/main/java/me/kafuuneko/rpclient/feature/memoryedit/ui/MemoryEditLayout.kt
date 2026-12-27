package me.kafuuneko.rpclient.feature.memoryedit.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.FilterListOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.memoryedit.model.MemoryEditEntryItem
import me.kafuuneko.rpclient.feature.memoryedit.model.MemoryEditInheritedItem
import me.kafuuneko.rpclient.feature.memoryedit.model.MemoryEditOwnerUiModel
import me.kafuuneko.rpclient.feature.memoryedit.model.MemoryEditSettingsUiModel
import me.kafuuneko.rpclient.feature.memoryedit.presentation.MemoryEditContentState
import me.kafuuneko.rpclient.feature.memoryedit.presentation.MemoryEditLoadState
import me.kafuuneko.rpclient.feature.memoryedit.presentation.MemoryEditTab
import me.kafuuneko.rpclient.feature.memoryedit.presentation.MemoryEditUiIntent
import me.kafuuneko.rpclient.feature.memoryedit.presentation.MemoryEditUiState
import me.kafuuneko.rpclient.libs.memory.MemoryKind
import me.kafuuneko.rpclient.libs.memory.MemoryRef
import me.kafuuneko.rpclient.libs.memory.MemoryStatus
import me.kafuuneko.rpclient.libs.memory.MemoryTable
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AccentIndigoColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.PageButton
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpEmptyStateCard
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpMetaPill
import me.kafuuneko.rpclient.ui.widgets.RpMetaRow
import me.kafuuneko.rpclient.ui.widgets.RpPanel
import me.kafuuneko.rpclient.ui.widgets.RpSegmentedTabs
import me.kafuuneko.rpclient.ui.widgets.RpTagPill
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor
import me.kafuuneko.rpclient.ui.widgets.pageFilterChipColors

/**
 * 渲染角色、单聊及群聊记忆共用的编辑器。
 *
 * @param state 编辑器及其弹窗的状态。
 * @param emit 提交编辑器中的用户操作。
 */
@Composable
fun MemoryEditLayout(
    state: MemoryEditUiState,
    emit: MemoryEditUiIntent.() -> Unit,
) {
    BackHandler(enabled = state is MemoryEditUiState.Normal) {
        MemoryEditUiIntent.Back.emit()
    }
    when (state) {
        MemoryEditUiState.None -> Unit
        is MemoryEditUiState.Finished -> MemoryEditLayout(state = state.previous, emit = {})
        is MemoryEditUiState.Normal -> {
            NormalView(state = state, emit = emit)
            DialogSwitch(state = state, emit = emit)
        }
    }
}

@Composable
private fun NormalView(
    state: MemoryEditUiState.Normal,
    emit: MemoryEditUiIntent.() -> Unit,
) {
    // 汇总加载完成态、交互使能态、目标范围与双分页独立滚动状态。
    val ready = state.content.phase == MemoryEditLoadState.Loaded
    val enabled = ready && !state.busy && !state.choosingDocument
    val isSessionTarget = state.target !is MemoryTarget.Character
    val scopeListState = rememberLazyListState()
    val inheritedListState = rememberLazyListState()
    val activeListState = if (!isSessionTarget || state.content.tab == MemoryEditTab.Scope) {
        scopeListState
    } else {
        inheritedListState
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor()),
    ) {
        // 顶栏整合范围归属副标题，并将低频会话策略开关与导入导出收拢至右侧操作区。
        AppTopBar(
            title = stringResource(R.string.memory_editor),
            subtitle = resolveTopBarSubtitle(state = state),
            onBack = { MemoryEditUiIntent.Back.emit() },
            actions = {
                if (isSessionTarget && state.settings != null) {
                    IconButton(
                        onClick = { MemoryEditUiIntent.ShowSessionSettings.emit() },
                        enabled = enabled,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = stringResource(R.string.memory_session_settings),
                            tint = if (state.settings.recall) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onBackground
                            },
                        )
                    }
                }
                IconButton(
                    onClick = { MemoryEditUiIntent.Create.emit() },
                    enabled = enabled,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.add),
                    )
                }
                TopBarTransferMenu(enabled = enabled, emit = emit)
            },
        )
        // 会话范围将分段切换条固定在顶栏下方，滚动长列表时仍可一步切换继承视图。
        if (isSessionTarget && ready && state.settings != null) {
            SessionMemoryTabs(
                content = state.content,
                onSelect = { tab -> MemoryEditUiIntent.SelectTab(tab).emit() },
            )
        }
        RpLazyColumn(
            state = activeListState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = 18.dp,
                top = 8.dp,
                end = 18.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.content.phase == MemoryEditLoadState.Loading) {
                item(key = "loading") { LoadingPanel() }
            } else if (state.content.phase == MemoryEditLoadState.Failed) {
                item(key = "failed") { FailedPanel(onRetry = { MemoryEditUiIntent.Refresh.emit() }) }
            } else {
                memoryContentItems(
                    state = state,
                    isSessionTarget = isSessionTarget,
                    enabled = enabled,
                    emit = emit,
                )
            }
        }
    }
}

private fun LazyListScope.memoryContentItems(
    state: MemoryEditUiState.Normal,
    isSessionTarget: Boolean,
    enabled: Boolean,
    emit: MemoryEditUiIntent.() -> Unit,
) {
    // 角色范围直接展示自有条目；会话范围按分段在自有条目与只读继承间切换。
    if (!isSessionTarget || state.content.tab == MemoryEditTab.Scope) {
        scopeTabItems(
            state = state,
            isSessionTarget = isSessionTarget,
            enabled = enabled,
            emit = emit,
        )
    } else {
        inheritedTabItems(
            state = state,
            enabled = enabled,
            emit = emit,
        )
    }
}

private fun LazyListScope.scopeTabItems(
    state: MemoryEditUiState.Normal,
    isSessionTarget: Boolean,
    enabled: Boolean,
    emit: MemoryEditUiIntent.() -> Unit,
) {
    // 仅当当前范围已有记忆条目时展示搜索与快捷筛选区，零条目首屏保持极简聚焦。
    if (state.content.totalCount > 0) {
        item(key = "search_bar") {
            MemorySearchAndFilterRow(
                query = state.content.query,
                advancedFilterCount = state.content.advancedFilterCount,
                enabled = enabled,
                onQueryChange = { query ->
                    MemoryEditUiIntent.Search(
                        query = query,
                        kind = state.content.kind,
                        pinnedOnly = state.content.pinnedOnly,
                    ).emit()
                },
                onOpenFilter = { MemoryEditUiIntent.ShowFilterDialog.emit() },
            )
        }
        item(key = "quick_filters") {
            MemoryQuickFilterBar(
                state = state,
                enabled = enabled,
                emit = emit,
            )
        }
    }
    // 区分“本范围尚无条目”与“筛选无匹配项”两种空态，避免给出误导性的恢复操作。
    if (state.content.totalCount == 0) {
        item(key = "empty_scope") {
            EmptyScopePanel(
                isSessionTarget = isSessionTarget,
                inheritedCount = state.content.inherited.size,
                enabled = enabled,
                onCreate = { MemoryEditUiIntent.Create.emit() },
                onViewInherited = {
                    MemoryEditUiIntent.SelectTab(MemoryEditTab.Inherited).emit()
                },
            )
        }
        return
    }
    if (state.content.entries.isEmpty()) {
        item(key = "filter_empty_scope") {
            FilterEmptyScopePanel(
                showClearAction = state.content.hasActiveFilters,
                enabled = enabled,
                onClear = { MemoryEditUiIntent.ClearFilters.emit() },
            )
        }
        return
    }
    items(
        items = state.content.entries,
        key = { entry -> entry.uuid },
    ) { entry ->
        EntryCard(
            entry = entry,
            state = state,
            enabled = enabled,
            emit = emit,
        )
    }
}

private fun LazyListScope.inheritedTabItems(
    state: MemoryEditUiState.Normal,
    enabled: Boolean,
    emit: MemoryEditUiIntent.() -> Unit,
) {
    // 顶部横幅提示只读继承与开关状态，并附带直达策略设置与原角色通用记忆的快捷入口。
    item(key = "inherited_notice") {
        InheritedNoticeBanner(
            inheritEnabled = state.settings?.inherit != false,
            characters = state.settings?.characters.orEmpty(),
            enabled = enabled,
            onOpenSettings = { MemoryEditUiIntent.ShowSessionSettings.emit() },
            onOpenCharacter = { characterId ->
                MemoryEditUiIntent.OpenCharacterMemory(characterId).emit()
            },
        )
    }
    if (state.content.inherited.isEmpty()) {
        item(key = "empty_inherited") { EmptyInheritedPanel() }
        return
    }
    items(
        items = state.content.inherited,
        key = { item -> "inherited/${item.entry.uuid}" },
    ) { item ->
        InheritedEntryCard(
            owner = item.owner,
            entry = item.entry,
            state = state,
            enabled = enabled,
            onOpenCharacter = {
                MemoryEditUiIntent.OpenCharacterMemory(item.owner.id).emit()
            },
            onOverride = { MemoryEditUiIntent.Override(item.entry).emit() },
        )
    }
}

@Composable
private fun resolveTopBarSubtitle(state: MemoryEditUiState.Normal): String {
    // 组合范围标签与目标标题；未命名单聊回退展示绑定角色名，保持顶部归属清晰。
    val scopeLabel = stringResource(
        when (state.target) {
            is MemoryTarget.Character -> R.string.memory_scope_character
            is MemoryTarget.Chat -> R.string.prompt_scope_chat
            is MemoryTarget.Group -> R.string.prompt_scope_group
        },
    )
    val displayTitle = state.title.ifBlank {
        state.settings?.characters?.singleOrNull()?.name.orEmpty()
    }
    return listOf(scopeLabel, displayTitle)
        .filter { part -> part.isNotBlank() }
        .joinToString(separator = " · ")
}

@Composable
private fun TopBarTransferMenu(
    enabled: Boolean,
    emit: MemoryEditUiIntent.() -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    // 导入与导出统一收拢在更多菜单内，图标方向与全应用保持一致。
    Box {
        // 顶栏更多操作入口按钮。
        IconButton(
            onClick = { expanded = true },
            enabled = enabled,
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = stringResource(R.string.more),
            )
        }
        // 下拉菜单包含独立记忆包的导入与导出入口。
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.memory_import)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.FileDownload,
                        contentDescription = null,
                    )
                },
                onClick = {
                    expanded = false
                    MemoryEditUiIntent.ImportClick.emit()
                },
            )
            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.memory_export)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.FileUpload,
                        contentDescription = null,
                    )
                },
                onClick = {
                    expanded = false
                    MemoryEditUiIntent.ExportClick.emit()
                },
            )
        }
    }
}

@Composable
private fun SessionMemoryTabs(
    content: MemoryEditContentState,
    onSelect: (MemoryEditTab) -> Unit,
) {
    // 复用应用级分段切换条展示当前范围与只读继承条目数量，布局与记忆目录页一致。
    RpSegmentedTabs(
        tabs = MemoryEditTab.entries,
        selectedTab = content.tab,
        onTabSelected = onSelect,
        tabLabel = { tab ->
            when (tab) {
                MemoryEditTab.Scope -> stringResource(
                    R.string.memory_tab_current,
                    content.totalCount,
                )

                MemoryEditTab.Inherited -> stringResource(
                    R.string.memory_tab_inherited,
                    content.inherited.size,
                )
            }
        },
        modifier = Modifier.padding(start = 18.dp, top = 10.dp, end = 18.dp, bottom = 6.dp),
    )
}

@Composable
private fun MemorySearchAndFilterRow(
    query: String,
    advancedFilterCount: Int,
    enabled: Boolean,
    onQueryChange: (String) -> Unit,
    onOpenFilter: () -> Unit,
) {
    // 搜索框与高级筛选入口同排对齐，补齐玻璃底板与图标避免壁纸模式下文字悬空。
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PageOutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .weight(1f)
                .generalContentBackground(RoundedCornerShape(14.dp)),
            enabled = enabled,
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                )
            },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(
                        onClick = { onQueryChange("") },
                        enabled = enabled,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.clear_search),
                        )
                    }
                }
            } else {
                null
            },
            placeholder = {
                Text(
                    text = stringResource(R.string.search_entries_placeholder),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
        )
        FilterTriggerButton(
            activeCount = advancedFilterCount,
            enabled = enabled,
            onClick = onOpenFilter,
        )
    }
}

@Composable
private fun FilterTriggerButton(
    activeCount: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // 高级筛选激活时高亮底色并附带数字角标，高透明壁纸下以主色维持清晰对比。
    val hasActive = activeCount > 0
    val containerColor = if (hasActive) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surface
    }
    val contentColor = if (hasActive) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val borderColor = if (hasActive) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    }
    AppSurface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.height(56.dp),
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(width = if (hasActive) 1.dp else 0.5.dp, color = borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.FilterList,
                contentDescription = stringResource(R.string.memory_filter_button),
                tint = contentColor,
                modifier = Modifier.size(20.dp),
            )
            if (hasActive) {
                Text(
                    text = activeCount.toString(),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                )
            }
        }
    }
}

@Composable
private fun MemoryQuickFilterBar(
    state: MemoryEditUiState.Normal,
    enabled: Boolean,
    emit: MemoryEditUiIntent.() -> Unit,
) {
    val filter = state.content
    fun updateSearch(
        kind: MemoryKind? = filter.kind,
        pinned: Boolean = filter.pinnedOnly,
    ) {
        MemoryEditUiIntent.Search(
            query = filter.query,
            kind = kind,
            pinnedOnly = pinned,
        ).emit()
    }
    // 单行横向滚动承载已激活高级条件、置顶开关与互斥分类，避免多行碎片化堆叠。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 已在筛选弹窗中开启的高级条件前置外显，支持一键取消。
        if (filter.status != null) {
            ActiveFilterChip(
                label = stringResource(statusLabel(filter.status)),
                enabled = enabled,
                onClear = {
                    MemoryEditUiIntent.Filter(null, filter.persona, filter.audience).emit()
                },
            )
        }
        if (filter.persona != -1L) {
            ActiveFilterChip(
                label = stringResource(
                    R.string.memory_filter_value,
                    stringResource(R.string.memory_persona),
                    personaLabel(filter.persona.takeIf { it > 0L }, state),
                ),
                enabled = enabled,
                onClear = {
                    MemoryEditUiIntent.Filter(filter.status, -1L, filter.audience).emit()
                },
            )
        }
        if (filter.audience != -1L) {
            ActiveFilterChip(
                label = stringResource(
                    R.string.memory_filter_value,
                    stringResource(R.string.memory_audience),
                    audienceLabel(filter.audience.takeIf { it > 0L }, state),
                ),
                enabled = enabled,
                onClear = {
                    MemoryEditUiIntent.Filter(filter.status, filter.persona, -1L).emit()
                },
            )
        }
        if (filter.advancedFilterCount > 0) {
            FilterGroupDivider()
        }
        // 置顶为可叠加属性，带图钉图标与细分隔线区分于右侧互斥分类。
        MemoryFilterChip(
            selected = filter.pinnedOnly,
            enabled = enabled,
            label = stringResource(R.string.memory_pinned),
            unselectedLeadingIcon = Icons.Rounded.PushPin,
            onClick = { updateSearch(pinned = !filter.pinnedOnly) },
        )
        FilterGroupDivider()
        MemoryKind.entries.forEach { kind ->
            MemoryFilterChip(
                selected = kind == filter.kind,
                enabled = enabled,
                label = stringResource(kindLabel(kind)),
                onClick = { updateSearch(kind = kind.takeUnless { it == filter.kind }) },
            )
        }
    }
}

@Composable
private fun FilterGroupDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(18.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    )
}

@Composable
private fun ActiveFilterChip(
    label: String,
    enabled: Boolean,
    onClear: () -> Unit,
) {
    // 弹窗中生效的高级筛选条件以外显胶囊呈现，点击即可单项清除。
    PageFilterChip(
        selected = true,
        onClick = onClear,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingIcon = {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.memory_clear_filters),
                modifier = Modifier.size(16.dp),
            )
        },
        border = FilterChipDefaults.filterChipBorder(
            enabled = enabled,
            selected = true,
            selectedBorderColor = MaterialTheme.colorScheme.primary,
            selectedBorderWidth = 1.dp,
            borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
        colors = pageFilterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            selectedTrailingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    )
}

private data class EntryCardVisualStyle(
    val accentBarColor: Color,
    val borderStroke: BorderStroke,
    val containerColor: Color,
    val ambientBrush: Brush,
)

@Composable
private fun rememberEntryCardVisualStyle(entry: MemoryEditEntryItem): EntryCardVisualStyle {
    val isInvalidated = entry.status == MemoryStatus.Invalidated
    val isDisputed = entry.status == MemoryStatus.Disputed
    val isPinned = entry.pinned
    // 用左侧状态条和底板色阶区分生效、置顶、待核实与已失效条目。
    val accentBarColor = when {
        isInvalidated -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
        isDisputed -> AccentAmberColor
        isPinned -> MaterialTheme.colorScheme.primary
        else -> AccentEmeraldColor
    }
    val borderStroke = when {
        isDisputed -> BorderStroke(width = 1.dp, color = AccentAmberColor.copy(alpha = 0.45f))
        isPinned && !isInvalidated -> BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
        )

        else -> BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        )
    }
    val containerColor = if (isInvalidated) {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val ambientBrush = remember(accentBarColor, isInvalidated) {
        if (isInvalidated) {
            Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
        } else {
            Brush.horizontalGradient(
                colors = listOf(
                    accentBarColor.copy(alpha = 0.06f),
                    accentBarColor.copy(alpha = 0.015f),
                    Color.Transparent,
                ),
            )
        }
    }
    return EntryCardVisualStyle(
        accentBarColor = accentBarColor,
        borderStroke = borderStroke,
        containerColor = containerColor,
        ambientBrush = ambientBrush,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryCard(
    entry: MemoryEditEntryItem,
    state: MemoryEditUiState.Normal,
    enabled: Boolean,
    emit: MemoryEditUiIntent.() -> Unit,
) {
    val visual = rememberEntryCardVisualStyle(entry = entry)
    val isInvalidated = entry.status == MemoryStatus.Invalidated
    val isDisputed = entry.status == MemoryStatus.Disputed
    // 整卡点击进入编辑弹窗，卡片内部依次展示状态行、正文与底行元数据。
    AppCard(
        onClick = { MemoryEditUiIntent.Edit(entry).emit() },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = visual.containerColor),
        border = visual.borderStroke,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .background(visual.ambientBrush),
        ) {
            Box(
                modifier = Modifier
                    .padding(start = 12.dp, top = 12.dp, bottom = 12.dp)
                    .width(4.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(2.dp))
                    .background(visual.accentBarColor),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp, top = 10.dp, end = 8.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 顶行展示类型、状态、置顶标记与收拢后的更多操作菜单。
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        RpTagPill(text = stringResource(kindLabel(entry.kind)))
                        StatusPill(status = entry.status)
                        if (entry.pinned) PinnedBadge()
                    }
                    EntryOverflowMenu(
                        entry = entry,
                        showPromote = state.target !is MemoryTarget.Character,
                        enabled = enabled,
                        emit = emit,
                    )
                }
                // 正文区域保持舒适行高，已失效条目降低对比度以退居次要层级。
                Text(
                    text = entry.body,
                    modifier = Modifier.padding(end = 8.dp),
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                    color = MaterialTheme.colorScheme.onSurface.copy(
                        alpha = if (isInvalidated) 0.56f else 1f,
                    ),
                )
                EntryCardMetaFooter(
                    entry = entry,
                    state = state,
                    isDisputed = isDisputed,
                    enabled = enabled,
                    emit = emit,
                )
            }
        }
    }
}

@Composable
private fun EntryCardMetaFooter(
    entry: MemoryEditEntryItem,
    state: MemoryEditUiState.Normal,
    isDisputed: Boolean,
    enabled: Boolean,
    emit: MemoryEditUiIntent.() -> Unit,
) {
    // 汇总重要度、人设、可见范围及局部覆盖标记。
    val metaItems = buildList {
        add(stringResource(R.string.memory_importance, entry.importance))
        add(personaLabel(entry.personaId, state))
        if (state.target !is MemoryTarget.Character) {
            add(audienceLabel(entry.privateCharacterId, state))
        }
        if (entry.overrideCharacterMemoryId != null) {
            add(stringResource(R.string.memory_override_badge))
        }
    }
    // 底行左侧展示元数据，待核实条目右侧额外提供快捷确认操作。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            RpMetaRow(items = metaItems)
        }
        if (isDisputed) {
            QuickConfirmBadge(
                enabled = enabled,
                onClick = { MemoryEditUiIntent.Confirm(entry).emit() },
            )
        }
    }
}

@Composable
private fun EntryOverflowMenu(
    entry: MemoryEditEntryItem,
    showPromote: Boolean,
    enabled: Boolean,
    emit: MemoryEditUiIntent.() -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    // 次级与危险操作统一收纳，保持每张卡片的阅读密度与整洁感。
    Box {
        IconButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = stringResource(R.string.more),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        // 按常规操作、可选跨范围提升和危险删除分段排布菜单项。
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            val trigger: (MemoryEditUiIntent) -> Unit = { intent ->
                expanded = false
                intent.emit()
            }
            EntryMenuActionItem(
                label = stringResource(R.string.edit),
                icon = Icons.Rounded.Edit,
                onClick = { trigger(MemoryEditUiIntent.Edit(entry)) },
            )
            EntryMenuActionItem(
                label = stringResource(R.string.confirm),
                icon = Icons.Rounded.CheckCircle,
                onClick = { trigger(MemoryEditUiIntent.Confirm(entry)) },
            )
            EntryMenuActionItem(
                label = stringResource(R.string.memory_history),
                icon = Icons.Rounded.History,
                onClick = { trigger(MemoryEditUiIntent.ShowHistoryDialog(entry)) },
            )
            EntryMenuActionItem(
                label = stringResource(R.string.memory_scope),
                icon = Icons.Rounded.Visibility,
                onClick = { trigger(MemoryEditUiIntent.ShowScopeDialog(entry)) },
            )
            if (showPromote) {
                EntryMenuActionItem(
                    label = stringResource(R.string.memory_promote),
                    icon = Icons.Rounded.NorthEast,
                    onClick = { trigger(MemoryEditUiIntent.ShowPromoteDialog(entry)) },
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            EntryMenuActionItem(
                label = stringResource(R.string.delete),
                icon = Icons.Rounded.DeleteOutline,
                tint = MaterialTheme.colorScheme.error,
                onClick = { trigger(MemoryEditUiIntent.ShowDeleteDialog(entry)) },
            )
        }
    }
}

@Composable
private fun EntryMenuActionItem(
    label: String,
    icon: ImageVector,
    tint: Color = Color.Unspecified,
    onClick: () -> Unit,
) {
    // 默认图标沿用次级前景色，危险操作按调用方传入的错误色高亮。
    val iconTint = if (tint == Color.Unspecified) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        tint
    }
    DropdownMenuItem(
        text = { Text(text = label, color = tint) },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
            )
        },
        onClick = onClick,
    )
}

@Composable
private fun PinnedBadge() {
    // 置顶徽章采用主题色浅底微边框呈现。
    AppSurface(
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
        ),
    ) {
        // 图钉图标与简短置顶文案并排显示。
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.PushPin,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = stringResource(R.string.memory_pinned),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun QuickConfirmBadge(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // 待核实条目的快捷确认胶囊，使用琥珀强调色提示需人工核对。
    AppSurface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = AccentAmberColor.copy(alpha = 0.14f),
        border = BorderStroke(width = 0.5.dp, color = AccentAmberColor.copy(alpha = 0.35f)),
    ) {
        // 勾选图标与确认文案紧凑排列。
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = AccentAmberColor,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = stringResource(R.string.confirm),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = AccentAmberColor,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InheritedNoticeBanner(
    inheritEnabled: Boolean,
    characters: List<MemoryEditOwnerUiModel>,
    enabled: Boolean,
    onOpenSettings: () -> Unit,
    onOpenCharacter: (Long) -> Unit,
) {
    // 按会话是否开启继承开关选择提示图标与配色。
    val icon = if (inheritEnabled) Icons.Rounded.Info else Icons.Rounded.Link
    val tint = if (inheritEnabled) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        AccentAmberColor
    }
    // 顶部提示条说明只读继承状态，并提供直达会话记忆设置或角色通用记忆的快捷入口。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(
                        if (inheritEnabled) {
                            R.string.memory_inherited
                        } else {
                            R.string.memory_inherited_disabled_hint
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!inheritEnabled || characters.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!inheritEnabled) {
                        BannerActionShortcutPill(
                            icon = Icons.Rounded.Tune,
                            text = stringResource(R.string.memory_session_settings),
                            enabled = enabled,
                            onClick = onOpenSettings,
                        )
                    }
                    val singleCharacter = characters.size == 1
                    characters.forEach { owner ->
                        CharacterMemoryShortcutPill(
                            text = if (singleCharacter) {
                                stringResource(R.string.memory_open_character_memory)
                            } else {
                                owner.name
                            },
                            enabled = enabled,
                            onClick = { onOpenCharacter(owner.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BannerActionShortcutPill(
    icon: ImageVector,
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // 继承关闭提示栏内的策略入口胶囊，采用琥珀轻强调提醒用户可一键开启。
    AppSurface(
        shape = RoundedCornerShape(9.dp),
        color = AccentAmberColor.copy(alpha = 0.14f),
        border = BorderStroke(
            width = 0.5.dp,
            color = AccentAmberColor.copy(alpha = 0.30f),
        ),
    ) {
        Row(
            modifier = Modifier
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = AccentAmberColor,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = AccentAmberColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InheritedEntryCard(
    owner: MemoryEditOwnerUiModel,
    entry: MemoryEditEntryItem,
    state: MemoryEditUiState.Normal,
    enabled: Boolean,
    onOpenCharacter: () -> Unit,
    onOverride: () -> Unit,
) {
    // 只读继承卡片使用柔和次级表面与可点击角色标签，方便直达原角色通用记忆进行维护。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        ),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 顶部展示可直达角色记忆的来源标签、记忆类别及置顶标记。
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                CharacterMemoryShortcutPill(
                    text = owner.name,
                    enabled = enabled,
                    onClick = onOpenCharacter,
                )
                RpMetaPill(text = stringResource(kindLabel(entry.kind)))
                if (entry.pinned) {
                    PinnedBadge()
                }
            }
            Text(
                text = entry.body,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                color = MaterialTheme.colorScheme.onSurface,
            )
            // 底部汇总重要度与人设，并提供创建本会话局部覆盖入口。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    RpMetaRow(
                        items = listOf(
                            stringResource(R.string.memory_importance, entry.importance),
                            personaLabel(entry.personaId, state),
                        ),
                    )
                }
                OverrideActionPill(enabled = enabled, onClick = onOverride)
            }
        }
    }
}

@Composable
private fun CharacterMemoryShortcutPill(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // 带角色图标与右箭头的轻强调胶囊，使用内层 clickable 避免可点击 Surface 注入 48dp 最小高度导致与同行标签错位。
    AppSurface(
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.48f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
        ),
    ) {
        Row(
            modifier = Modifier
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.80f),
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@Composable
private fun OverrideActionPill(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // 为只读继承条目提供醒目的局部覆盖入口按钮。
    AppSurface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
        ),
    ) {
        // 编辑图标与覆盖文案并排展示。
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Edit,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = stringResource(R.string.memory_override),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun LoadingPanel() {
    RpPanel {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
            Text(
                text = stringResource(R.string.loading),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FailedPanel(onRetry: () -> Unit) {
    // 展示加载失败状态卡片，允许用户重新订阅记忆列表。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 错误图标与本地化失败原因。
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RpIconBubble(
                    icon = Icons.Rounded.ErrorOutline,
                    contentColor = MaterialTheme.colorScheme.error,
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.error),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.memory_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // 右下角重试操作按钮。
            PageButton(
                onClick = onRetry,
                modifier = Modifier.align(Alignment.End),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(text = stringResource(R.string.retry))
            }
        }
    }
}

@Composable
private fun EmptyScopePanel(
    isSessionTarget: Boolean,
    inheritedCount: Int,
    enabled: Boolean,
    onCreate: () -> Unit,
    onViewInherited: () -> Unit,
) {
    // 使用应用统一居中空态卡片，提供清晰的新建动作与可选的继承记忆快捷入口。
    RpEmptyStateCard(
        icon = Icons.Rounded.Psychology,
        title = stringResource(
            if (isSessionTarget) {
                R.string.memory_empty_session_title
            } else {
                R.string.memory_empty_character_title
            },
        ),
        subtitle = stringResource(R.string.memory_empty_desc),
        iconColor = AccentEmeraldColor,
        iconContainerColor = AccentEmeraldColor.copy(alpha = 0.14f),
        actions = {
            PageButton(
                onClick = onCreate,
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = stringResource(R.string.memory_create_action))
            }
            if (isSessionTarget && inheritedCount > 0) {
                PageOutlinedButton(
                    onClick = onViewInherited,
                    enabled = enabled,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(
                        text = stringResource(
                            R.string.memory_view_inherited_action,
                            inheritedCount,
                        ),
                    )
                }
            }
        },
    )
}

@Composable
private fun FilterEmptyScopePanel(
    showClearAction: Boolean,
    enabled: Boolean,
    onClear: () -> Unit,
) {
    // 区分“真无记忆”与“筛选无匹配”，后者提供一键重置全部条件的恢复入口。
    RpEmptyStateCard(
        icon = Icons.Rounded.FilterListOff,
        title = stringResource(R.string.memory_filter_empty_title),
        subtitle = stringResource(R.string.memory_filter_empty_desc),
        actions = if (showClearAction) {
            {
                PageButton(
                    onClick = onClear,
                    enabled = enabled,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(text = stringResource(R.string.memory_clear_filters))
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun EmptyInheritedPanel() {
    // 当前会话无可用角色继承条目时沿用居中空态卡片，与自有记忆页保持一致视觉节奏。
    RpEmptyStateCard(
        icon = Icons.Rounded.Link,
        title = stringResource(R.string.memory_inherited_empty),
        iconColor = AccentIndigoColor,
        iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
    )
}

/** 列表快捷筛选栏使用的紧凑筛选胶囊。 */
@Composable
private fun MemoryFilterChip(
    selected: Boolean,
    enabled: Boolean,
    label: String,
    unselectedLeadingIcon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val leadingIconVector = if (selected) Icons.Rounded.Check else unselectedLeadingIcon
    // 选中态附带勾选图标与主色边框，未选中态使用标准表面色以匹配卡片与搜索框玻璃层级。
    PageFilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        leadingIcon = leadingIconVector?.let { vector ->
            {
                Icon(
                    imageVector = vector,
                    contentDescription = null,
                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                )
            }
        },
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            )
        },
        border = FilterChipDefaults.filterChipBorder(
            enabled = enabled,
            selected = selected,
            selectedBorderColor = MaterialTheme.colorScheme.primary,
            selectedBorderWidth = 1.dp,
            borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
        colors = pageFilterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
            containerColor = MaterialTheme.colorScheme.surface,
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    )
}

/** 带语义圆点的状态徽章，复用模型卡片的状态胶囊视觉范式。 */
@Composable
private fun StatusPill(status: MemoryStatus) {
    // 按记忆生效、待核实与已失效状态映射对应强调色。
    val dotColor = when (status) {
        MemoryStatus.Active -> AccentEmeraldColor
        MemoryStatus.Disputed -> AccentAmberColor
        MemoryStatus.Invalidated -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    // 胶囊内左侧展示色点，右侧展示本地化状态文本。
    AppSurface(
        shape = RoundedCornerShape(9.dp),
        color = dotColor.copy(alpha = 0.12f),
        border = BorderStroke(width = 0.5.dp, color = dotColor.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(dotColor, CircleShape),
            )
            Text(
                text = stringResource(statusLabel(status)),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = dotColor,
                maxLines = 1,
            )
        }
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true, locale = "zh")
@Composable
private fun MemoryEditEmptySessionPreview() {
    // 预览本会话零条自有记忆且存在继承记忆时的清爽空态引导布局。
    val inheritedEntry = MemoryEditEntryItem(
        ref = MemoryRef(table = MemoryTable.Character, id = 1L),
        target = MemoryTarget.Character(10L),
        uuid = "preview-inherited-1",
        body = "偏好下雨天坐在靠窗的位置听白噪音。",
        kind = MemoryKind.preference,
        status = MemoryStatus.Active,
        importance = 70,
        pinned = false,
        personaId = null,
        privateCharacterId = null,
        overrideCharacterMemoryId = null,
        currentRevision = 1L,
    )
    AppTheme(dynamicColor = false) {
        MemoryEditLayout(
            state = MemoryEditUiState.Normal(
                target = MemoryTarget.Chat(1L),
                title = "",
                settings = MemoryEditSettingsUiModel(
                    title = "",
                    characters = listOf(MemoryEditOwnerUiModel(id = 10L, name = "Lyra")),
                    personaId = null,
                    inherit = true,
                    recall = false,
                ),
                content = MemoryEditContentState(
                    phase = MemoryEditLoadState.Loaded,
                    totalCount = 0,
                    entries = emptyList(),
                    inherited = listOf(
                        MemoryEditInheritedItem(
                            owner = MemoryEditOwnerUiModel(id = 10L, name = "Lyra"),
                            entry = inheritedEntry,
                        ),
                    ),
                ),
            ),
            emit = {},
        )
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true, locale = "zh")
@Composable
private fun MemoryEditLayoutPreview() {
    // 构造置顶生效与待核实局部覆盖两条预览示例。
    val sampleEntry = MemoryEditEntryItem(
        ref = MemoryRef(table = MemoryTable.Group, id = 1L),
        target = MemoryTarget.Group(1L),
        uuid = "preview-1",
        body = "Alex 喝茶不加糖，平时更喜欢乌龙茶和焙茶。",
        kind = MemoryKind.preference,
        status = MemoryStatus.Active,
        importance = 80,
        pinned = true,
        personaId = null,
        privateCharacterId = null,
        overrideCharacterMemoryId = null,
        currentRevision = 2L,
    )
    val disputedEntry = MemoryEditEntryItem(
        ref = MemoryRef(table = MemoryTable.Group, id = 2L),
        target = MemoryTarget.Group(1L),
        uuid = "preview-2",
        body = "钟楼阁楼的铜钥匙藏在旧书桌最下层的暗格里。",
        kind = MemoryKind.clue,
        status = MemoryStatus.Disputed,
        importance = 65,
        pinned = false,
        personaId = null,
        privateCharacterId = 10L,
        overrideCharacterMemoryId = 5L,
        currentRevision = 1L,
    )
    // 使用固定主题渲染群聊记忆编辑器预览。
    AppTheme(dynamicColor = false) {
        MemoryEditLayout(
            state = MemoryEditUiState.Normal(
                target = MemoryTarget.Group(1L),
                title = "雨夜调查小队",
                settings = MemoryEditSettingsUiModel(
                    title = "雨夜调查小队",
                    characters = listOf(
                        MemoryEditOwnerUiModel(id = 10L, name = "Lyra"),
                        MemoryEditOwnerUiModel(id = 11L, name = "Mira"),
                    ),
                    personaId = null,
                    inherit = true,
                    recall = true,
                ),
                content = MemoryEditContentState(
                    phase = MemoryEditLoadState.Loaded,
                    totalCount = 2,
                    entries = listOf(sampleEntry, disputedEntry),
                ),
            ),
            emit = {},
        )
    }
}
