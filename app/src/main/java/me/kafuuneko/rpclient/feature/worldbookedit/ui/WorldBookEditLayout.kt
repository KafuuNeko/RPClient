package me.kafuuneko.rpclient.feature.worldbookedit.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScatterPlot
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.worldbookedit.model.WorldBookBudgetMode
import me.kafuuneko.rpclient.feature.worldbookedit.model.WorldBookEditForm
import me.kafuuneko.rpclient.feature.worldbookedit.model.WorldBookEntryListItem
import me.kafuuneko.rpclient.feature.worldbookedit.presentation.WorldBookEditDialogState
import me.kafuuneko.rpclient.feature.worldbookedit.presentation.WorldBookEditLoadState
import me.kafuuneko.rpclient.feature.worldbookedit.presentation.WorldBookEditMode
import me.kafuuneko.rpclient.feature.worldbookedit.presentation.WorldBookEditUiIntent
import me.kafuuneko.rpclient.feature.worldbookedit.presentation.WorldBookEditUiState
import me.kafuuneko.rpclient.feature.worldbookedit.presentation.WorldBookEntryFilter
import me.kafuuneko.rpclient.libs.vector.VectorIndexStatus
import me.kafuuneko.rpclient.model.WorldBookStrategy
import me.kafuuneko.rpclient.ui.dialog.AppConfirmDialog
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.PageLinearProgressIndicator
import me.kafuuneko.rpclient.ui.widgets.BatchSelectionActions
import me.kafuuneko.rpclient.ui.widgets.BatchSelectionIndicator
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpMarqueeText
import me.kafuuneko.rpclient.ui.widgets.RpSectionHeader
import me.kafuuneko.rpclient.ui.widgets.RpTagRow
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor
import me.kafuuneko.rpclient.ui.widgets.pageFilterChipColors
import me.kafuuneko.rpclient.ui.widgets.vectorFailureLabel
import me.kafuuneko.rpclient.ui.widgets.PageButton as Button
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip as FilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField as OutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.PageSwitch as Switch
import me.kafuuneko.rpclient.ui.widgets.RpPanel as Panel

/** 世界书元数据与条目列表编辑页 Compose 入口。 */
@Composable
fun WorldBookEditLayout(
    uiState: WorldBookEditUiState,
    emit: WorldBookEditUiIntent.() -> Unit,
) {
    BackHandler(
        enabled = uiState is WorldBookEditUiState.Normal,
        onBack = { WorldBookEditUiIntent.Back.emit() })
    when (uiState) {
        WorldBookEditUiState.None -> Unit
        is WorldBookEditUiState.Finished -> WorldBookEditLayout(
            uiState = uiState.previous,
            emit = {})

        is WorldBookEditUiState.Normal -> {
            WorldBookEditNormal(uiState, emit)
            DialogSwitch(uiState.dialogState, emit)
        }
    }
}

@Composable
private fun WorldBookEditNormal(
    state: WorldBookEditUiState.Normal,
    emit: WorldBookEditUiIntent.() -> Unit,
) {
    // 多选时保留搜索与过滤入口，隐藏保存操作以免与批量删除混淆。
    val selectionMode = state.entryListState.selectedEntryIds.isNotEmpty()
    val enabled = state.loadState == WorldBookEditLoadState.None
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor()),
    ) {
        AppTopBar(
            title = if (selectionMode) stringResource(
                R.string.selected_count,
                state.entryListState.selectedEntryIds.size
            )
            else if (state.mode == WorldBookEditMode.Create) stringResource(R.string.create_world_book) else stringResource(
                R.string.edit_world_book_title
            ),
            onBack = { WorldBookEditUiIntent.Back.emit() },
            actions = {
                if (selectionMode) {
                    BatchSelectionActions(
                        allSelected = state.entryListState.visibleEntries.isNotEmpty() &&
                            state.entryListState.visibleEntries.all { it.id in state.entryListState.selectedEntryIds },
                        canSelectAll = state.entryListState.visibleEntries.isNotEmpty(),
                        enabled = enabled,
                        onToggleAll = { WorldBookEditUiIntent.ToggleVisibleEntrySelection.emit() },
                        onDelete = { WorldBookEditUiIntent.DeleteSelectedEntriesClick.emit() },
                    )
                } else {
                    TopBarSaveButton(state, emit)
                }
            },
        )
        RpLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
            contentPadding = PaddingValues(
                start = 18.dp,
                top = 14.dp,
                end = 18.dp,
                bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (state.loadState == WorldBookEditLoadState.Loading) {
                item { LoadingPanel() }
            } else {
                item {
                    BasicPanel(
                        form = state.form,
                        activeCount = state.entryListState.activeCount,
                        loadState = state.loadState,
                        selectionMode = selectionMode,
                        emit = emit,
                    )
                }
                item {
                    VectorRecallPanel(
                        form = state.form,
                        vectorIndex = state.vectorIndex,
                        globalVectorRecallEnabled = state.globalVectorRecallEnabled,
                        enabled = enabled && !selectionMode,
                        emit = emit,
                    )
                }
                if (state.loadState == WorldBookEditLoadState.Deleting) {
                    item { LoadingPanel() }
                }
                item {
                    EntryHeader(
                        totalCount = state.entryListState.totalCount,
                        canAdd = enabled && !selectionMode,
                        emit = emit
                    )
                }
                if (state.entryListState.totalCount > 0) {
                    item {
                        EntrySearchBar(
                            query = state.entryListState.query,
                            onQueryChange = { text ->
                                WorldBookEditUiIntent.ChangeEntrySearchQuery(
                                    text
                                ).emit()
                            },
                            filterMode = state.entryListState.filter,
                            onFilterChange = { worldBookEntryFilter ->
                                WorldBookEditUiIntent.SelectEntryFilter(
                                    worldBookEntryFilter
                                ).emit()
                            },
                        )
                    }
                }
                if (state.entryListState.visibleEntries.isEmpty()) {
                    item { EmptyEntriesPanel(hasEntries = state.entryListState.totalCount > 0) }
                }
                state.entryListState.visibleEntries.forEach { entry ->
                    item(key = entry.id) {
                        EntryCard(
                            entry = entry,
                            selectionMode = selectionMode,
                            selected = entry.id in state.entryListState.selectedEntryIds,
                            enabled = enabled,
                            onLongClick = {
                                WorldBookEditUiIntent.BeginEntrySelection(entry.id).emit()
                            },
                            onClick = { WorldBookEditUiIntent.EditEntry(entry.id).emit() },
                            onToggleDisabled = { enabled ->
                                WorldBookEditUiIntent.ToggleEntryDisabled(
                                    entry.id,
                                    enabled
                                ).emit()
                            },
                        )
                    }
                }
                if (!selectionMode) {
                    item { ActionPanel(state, emit) }
                }
            }
        }
    }
}

@Composable
private fun LoadingPanel() {
    Panel {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator()
            Text(stringResource(R.string.loading))
        }
    }
}

@Composable
private fun BasicPanel(
    form: WorldBookEditForm,
    activeCount: Int,
    loadState: WorldBookEditLoadState,
    selectionMode: Boolean,
    emit: WorldBookEditUiIntent.() -> Unit,
) {
    // 多选期间保留元数据面板的位置，但冻结编辑入口，避免与条目删除混用。
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RpIconBubble(Icons.AutoMirrored.Rounded.MenuBook)
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                RpMarqueeText(
                    text = form.name.ifBlank { stringResource(R.string.world_book_title) },
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = stringResource(
                        R.string.world_book_stats_format,
                        stringResource(R.string.entry_count, form.entries.size),
                        stringResource(R.string.active_entries_count, activeCount),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                )
            }
            IconButton(
                enabled = loadState == WorldBookEditLoadState.None && !selectionMode,
                onClick = { WorldBookEditUiIntent.DeleteWorldBookClick.emit() },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = stringResource(R.string.delete)
                )
            }
        }
        OutlinedTextField(
            modifier = Modifier
                .fillMaxWidth()
                .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
            value = form.name,
            onValueChange = { text -> WorldBookEditUiIntent.ChangeName(text).emit() },
            label = { Text(stringResource(R.string.name)) },
            singleLine = true,
            enabled = loadState == WorldBookEditLoadState.None && !selectionMode,
            shape = RoundedCornerShape(12.dp),
        )
        WorldBookBudgetEditor(
            form = form,
            enabled = loadState == WorldBookEditLoadState.None && !selectionMode,
            emit = emit,
        )
    }
}

/** 单本世界书的语义召回策略与向量索引管理卡片，与基础元数据解耦以保持层次清晰。 */
@Composable
private fun VectorRecallPanel(
    form: WorldBookEditForm,
    vectorIndex: VectorIndexStatus?,
    globalVectorRecallEnabled: Boolean,
    enabled: Boolean,
    emit: WorldBookEditUiIntent.() -> Unit,
) {
    Panel {
        // 卡片首行展示语义召回图标、标题与当前生效的默认向量化模型摘要。
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RpIconBubble(
                icon = Icons.Rounded.ScatterPlot,
                size = 36.dp,
                contentColor = AccentEmeraldColor,
                containerColor = AccentEmeraldColor.copy(alpha = 0.14f),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.vector_recall),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                if (vectorIndex?.profileName != null && vectorIndex.model != null) {
                    Text(
                        text = stringResource(
                            R.string.vector_current,
                            vectorIndex.profileName,
                            vectorIndex.model,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 单本语义召回覆盖策略：关闭只影响语义检索，关键词和常驻条目继续沿用原规则。
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val modes = listOf(
                    null to R.string.world_book_budget_follow_global,
                    true to R.string.regex_enabled,
                    false to R.string.prompt_example_behavior_disabled,
                )
                modes.forEach { (mode, label) ->
                    FilterChip(
                        selected = form.vectorEnabled == mode,
                        onClick = { WorldBookEditUiIntent.SelectVectorMode(mode).emit() },
                        enabled = enabled,
                        label = { Text(stringResource(label)) },
                        shape = RoundedCornerShape(10.dp),
                        colors = pageFilterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(
                                alpha = 0.7f,
                            ),
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    )
                }
            }
            if (form.vectorEnabled == true) {
                // 仅在全局语义召回关闭而本书强制开启时提示，采用琥珀色横幅突出未生效风险。
                if (!globalVectorRecallEnabled) {
                    AppSurface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = AccentAmberColor.copy(alpha = 0.12f),
                        border = BorderStroke(
                            width = 0.6.dp,
                            color = AccentAmberColor.copy(alpha = 0.35f),
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = AccentAmberColor,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(R.string.vector_book_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = form.vectorThreshold,
                    onValueChange = { text ->
                        WorldBookEditUiIntent.ChangeVectorThreshold(text).emit()
                    },
                    label = { Text(stringResource(R.string.vector_threshold)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .generalContentBackground(
                            shape = RoundedCornerShape(12.dp),
                            hasLabel = true,
                        ),
                    singleLine = true,
                    enabled = enabled,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                OutlinedTextField(
                    value = form.vectorLimit,
                    onValueChange = { text ->
                        WorldBookEditUiIntent.ChangeVectorLimit(text).emit()
                    },
                    label = { Text(stringResource(R.string.vector_limit)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .generalContentBackground(
                            shape = RoundedCornerShape(12.dp),
                            hasLabel = true,
                        ),
                    singleLine = true,
                    enabled = enabled,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            }
        }

        // 仅当已保存的世界书包含向量化条目时展示索引状态与更新/重建/取消入口。
        if (!form.isNew && vectorIndex != null) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
            )
            VectorIndexSection(
                index = vectorIndex,
                enabled = enabled,
                emit = emit,
            )
        }
    }
}

/** 渲染单本世界书的实时向量索引统计、错误提示、构建进度与操作按钮。 */
@Composable
private fun VectorIndexSection(
    index: VectorIndexStatus,
    enabled: Boolean,
    emit: WorldBookEditUiIntent.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = stringResource(R.string.vector_index_section),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        // 就绪数常驻展示，待更新与失败数按需以独立语义色胶囊呈现。
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            VectorIndexCountPill(
                text = stringResource(R.string.vector_count_ready, index.ready),
                color = AccentEmeraldColor,
            )
            if (index.pending > 0) {
                VectorIndexCountPill(
                    text = stringResource(R.string.vector_count_pending, index.pending),
                    color = AccentAmberColor,
                )
            }
            if (index.failed > 0) {
                VectorIndexCountPill(
                    text = stringResource(R.string.vector_count_failed, index.failed),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        // 失败原因只展示脱敏后的结构化分类，不暴露服务端原文。
        index.failure?.let { failure ->
            AppSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                border = BorderStroke(
                    width = 0.6.dp,
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
                ),
            ) {
                Text(
                    text = stringResource(failure.vectorFailureLabel()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
        if (index.running) {
            PageLinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp)),
            )
        }
        // 依据任务运行与待更新状态提供对应的单本索引动作按钮。
        when {
            index.running -> PageOutlinedButton(
                onClick = { WorldBookEditUiIntent.CancelVectorIndex.emit() },
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.cancel))
            }

            index.pending + index.failed > 0 -> Button(
                onClick = { WorldBookEditUiIntent.UpdateVectorIndex(rebuild = false).emit() },
                enabled = enabled && index.canStart,
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Sync,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(
                        if (index.failed > 0) R.string.retry else R.string.vector_update,
                    ),
                )
            }

            index.canStart -> PageOutlinedButton(
                onClick = { WorldBookEditUiIntent.UpdateVectorIndex(rebuild = true).emit() },
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.vector_rebuild))
            }
        }
    }
}

/** 带语义色点的索引状态胶囊，与向量化设置页状态标签保持一致。 */
@Composable
private fun VectorIndexCountPill(
    text: String,
    color: Color,
) {
    // 状态圆点与数字共用语义色，避免不同索引计数之间混淆。
    AppSurface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(width = 0.5.dp, color = color.copy(alpha = 0.28f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(color = color, shape = CircleShape),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = color,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun WorldBookBudgetEditor(
    form: WorldBookEditForm,
    enabled: Boolean,
    emit: WorldBookEditUiIntent.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.world_book_token_budget),
            style = MaterialTheme.typography.titleSmall,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            WorldBookBudgetMode.entries.forEach { mode ->
                FilterChip(
                    selected = form.tokenBudgetMode == mode,
                    onClick = { WorldBookEditUiIntent.SelectTokenBudgetMode(mode).emit() },
                    enabled = enabled,
                    label = {
                        Text(stringResource(mode.titleRes()))
                    },
                )
            }
        }
        if (form.tokenBudgetMode == WorldBookBudgetMode.FixedTokens) {
            OutlinedTextField(
                modifier = Modifier
                    .fillMaxWidth()
                    .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
                value = form.tokenBudgetInput,
                onValueChange = { text ->
                    WorldBookEditUiIntent.ChangeTokenBudgetTokens(text).emit()
                },
                label = { Text(stringResource(R.string.world_book_budget_fixed_tokens)) },
                supportingText = if (form.resolvedTokenBudget == null) {
                    { Text(stringResource(R.string.world_book_budget_tokens_helper)) }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                enabled = enabled,
                isError = form.resolvedTokenBudget == null,
                shape = RoundedCornerShape(12.dp),
            )
        }
    }
}

private fun WorldBookBudgetMode.titleRes(): Int {
    return when (this) {
        WorldBookBudgetMode.FollowGlobal -> R.string.world_book_budget_follow_global
        WorldBookBudgetMode.FixedTokens -> R.string.world_book_budget_fixed_tokens
    }
}

@Composable
private fun EntryHeader(
    totalCount: Int,
    canAdd: Boolean,
    emit: WorldBookEditUiIntent.() -> Unit,
) {
    RpSectionHeader(
        title = stringResource(R.string.entries_with_count, totalCount),
        action = if (canAdd) stringResource(R.string.add) else null,
        onAction = { WorldBookEditUiIntent.AddEntry.emit() },
    )
}

@Composable
private fun EntrySearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    filterMode: WorldBookEntryFilter,
    onFilterChange: (WorldBookEntryFilter) -> Unit,
) {
    // 名称与关键词搜索可以和单个策略或启用状态筛选叠加。
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .generalContentBackground(RoundedCornerShape(12.dp)),
            placeholder = {
                Text(
                    text = stringResource(R.string.search_entries_placeholder),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = { Icon(imageVector = Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(imageVector = Icons.Rounded.Clear, contentDescription = null)
                    }
                }
            } else null,
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilterChip(
                selected = filterMode == WorldBookEntryFilter.All,
                onClick = { onFilterChange(WorldBookEntryFilter.All) },
                label = { Text(stringResource(R.string.filter_all)) },
            )
            FilterChip(
                selected = filterMode == WorldBookEntryFilter.Constant,
                onClick = { onFilterChange(WorldBookEntryFilter.Constant) },
                label = { Text(stringResource(R.string.filter_constant)) },
            )
            FilterChip(
                selected = filterMode == WorldBookEntryFilter.Keyword,
                onClick = { onFilterChange(WorldBookEntryFilter.Keyword) },
                label = { Text(stringResource(R.string.vector_keyword)) },
            )
            FilterChip(
                selected = filterMode == WorldBookEntryFilter.Vector,
                onClick = { onFilterChange(WorldBookEntryFilter.Vector) },
                label = { Text(stringResource(R.string.vector_strategy)) },
            )
            FilterChip(
                selected = filterMode == WorldBookEntryFilter.Enabled,
                onClick = { onFilterChange(WorldBookEntryFilter.Enabled) },
                label = { Text(stringResource(R.string.filter_enabled)) },
            )
            FilterChip(
                selected = filterMode == WorldBookEntryFilter.Disabled,
                onClick = { onFilterChange(WorldBookEntryFilter.Disabled) },
                label = { Text(stringResource(R.string.filter_disabled)) },
            )
        }
    }
}

@Composable
private fun EmptyEntriesPanel(hasEntries: Boolean = false) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RpIconBubble(Icons.Rounded.Description)
            Spacer(modifier = Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (hasEntries) {
                        stringResource(R.string.no_matching_entries)
                    } else {
                        stringResource(R.string.no_world_book_entries)
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = if (hasEntries) {
                        stringResource(R.string.no_matching_entries_desc)
                    } else {
                        stringResource(R.string.no_world_book_entries_desc)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryCard(
    entry: WorldBookEntryListItem,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    onLongClick: () -> Unit = {},
    onClick: () -> Unit,
    onToggleDisabled: (Boolean) -> Unit,
) {
    val alpha = if (entry.disabled) 0.55f else 1f
    val borderColor = when {
        selected -> MaterialTheme.colorScheme.primary
        entry.disabled -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
        entry.strategy == WorldBookStrategy.Constant -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    }

    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                if (selectionMode) {
                    this.selected = selected
                    role = Role.Checkbox
                }
            }
            .combinedClickable(
                enabled = enabled,
                onClick = onClick,
                onLongClick = if (selectionMode) null else onLongClick
            ),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(width = 1.dp, color = borderColor),
        colors = CardDefaults.cardColors(
            containerColor = when {
                selected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                entry.disabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
                else -> MaterialTheme.colorScheme.surface
            },
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val entryIndicatorColor = when {
                entry.disabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
                entry.strategy == WorldBookStrategy.Constant -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.secondary
            }
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(36.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color = entryIndicatorColor),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // 标题只使用剩余宽度，避免长名称将状态标签挤成竖排。
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = entry.name.ifBlank { stringResource(R.string.unnamed_entry) },
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    AppSurface(
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                    ) {
                        Text(
                            text = stringResource(entry.strategy.label),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (entry.strategy != WorldBookStrategy.Constant && entry.keywords.isNotEmpty()) {
                    RpTagRow(tags = entry.keywords, maxCount = 3)
                }
                Text(
                    text = stringResource(R.string.entry_order_depth, entry.order, entry.depth),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            if (selectionMode) {
                BatchSelectionIndicator(selected = selected)
            } else {
                Switch(
                    checked = !entry.disabled,
                    enabled = enabled,
                    onCheckedChange = { enabled -> onToggleDisabled(!enabled) },
                )
            }
        }
    }
}

@Composable
private fun ActionPanel(
    state: WorldBookEditUiState.Normal,
    emit: WorldBookEditUiIntent.() -> Unit,
) {
    // 次操作保留次级填充，透明度较高时仍与页面上的普通文字区分。
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.filledTonalButtonColors(),
            shape = RoundedCornerShape(12.dp),
            enabled = state.loadState == WorldBookEditLoadState.None,
            onClick = { WorldBookEditUiIntent.Back.emit() },
        ) {
            Text(stringResource(R.string.cancel))
        }
        Button(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(12.dp),
            enabled = state.loadState == WorldBookEditLoadState.None,
            onClick = { WorldBookEditUiIntent.SaveWorldBook.emit() },
        ) {
            Icon(imageVector = Icons.Rounded.Check, contentDescription = null)
            val saveButtonText = when {
                state.loadState == WorldBookEditLoadState.Saving -> stringResource(R.string.saving)
                state.mode == WorldBookEditMode.Create -> stringResource(R.string.create)
                else -> stringResource(R.string.save)
            }
            Text(text = saveButtonText)
        }
    }
}

@Composable
private fun TopBarSaveButton(
    state: WorldBookEditUiState.Normal,
    emit: WorldBookEditUiIntent.() -> Unit,
) {
    TextButton(
        enabled = state.loadState == WorldBookEditLoadState.None,
        onClick = { WorldBookEditUiIntent.SaveWorldBook.emit() },
    ) {
        Icon(imageVector = Icons.Rounded.Check, contentDescription = null)
        val saveButtonText = when {
            state.loadState == WorldBookEditLoadState.Saving -> stringResource(R.string.saving)
            state.mode == WorldBookEditMode.Create -> stringResource(R.string.create)
            else -> stringResource(R.string.save)
        }
        Text(text = saveButtonText)
    }
}

@Composable
private fun DialogSwitch(
    dialogState: WorldBookEditDialogState,
    emit: WorldBookEditUiIntent.() -> Unit,
) {
    // 条目删除立即持久化，与世界书元数据的放弃修改确认分别处理。
    when (dialogState) {
        WorldBookEditDialogState.None -> Unit
        is WorldBookEditDialogState.DeleteEntriesConfirm -> AppDangerDialog(
            onDismissRequest = { WorldBookEditUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.delete_selected_items_title),
            message = pluralStringResource(
                R.plurals.world_book_entry_batch_delete_message,
                dialogState.entryIds.size,
                dialogState.entryIds.size
            ),
            onConfirm = { WorldBookEditUiIntent.ConfirmDeleteSelectedEntries.emit() },
        )

        is WorldBookEditDialogState.DeleteConfirm -> AppDangerDialog(
            onDismissRequest = { WorldBookEditUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.delete_world_book_title),
            message = stringResource(R.string.delete_world_book_message, dialogState.worldBookName),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { WorldBookEditUiIntent.ConfirmDeleteWorldBook.emit() },
        )

        is WorldBookEditDialogState.IndexConfirm -> AppConfirmDialog(
            title = stringResource(
                if (dialogState.rebuild) R.string.vector_rebuild else R.string.vector_update,
            ),
            message = stringResource(
                R.string.vector_upload,
                1,
                dialogState.destination,
            ),
            onDismissRequest = { WorldBookEditUiIntent.DismissDialog.emit() },
            onConfirm = { WorldBookEditUiIntent.ConfirmVectorIndex.emit() },
        )

        WorldBookEditDialogState.UnsavedChangesConfirm -> AppDangerDialog(
            onDismissRequest = { WorldBookEditUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.unsaved_changes_title),
            message = stringResource(R.string.unsaved_changes_message),
            confirmText = stringResource(R.string.discard_changes),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { WorldBookEditUiIntent.ConfirmDiscardChanges.emit() },
        )
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun WorldBookEditLayoutPreview() {
    // 使用含关键词的向量化条目检查策略标签与条目开关的相对位置。
    AppTheme(dynamicColor = false) {
        WorldBookEditLayout(
            uiState = WorldBookEditUiState.Normal(
                mode = WorldBookEditMode.Edit,
                form = WorldBookEditForm(
                    id = 1L,
                    name = "World Setting",
                    entries = listOf(
                        element = WorldBookEntryListItem(
                            id = 1L,
                            name = "Old District",
                            keywords = listOf("district", "railway"),
                            strategy = WorldBookStrategy.Vector,
                            disabled = false,
                            order = 100,
                            depth = 0,
                        ),
                    ),
                ),
                vectorIndex = VectorIndexStatus(
                    ready = 8,
                    pending = 2,
                    failed = 0,
                    running = false,
                    canStart = true,
                    completed = false,
                    failure = null,
                    profileName = "OpenRouter",
                    model = "qwen/qwen3-embedding-8b",
                ),
            ),
            emit = {},
        )
    }
}

@Preview(name = "Entry card - Long title", widthDp = 320, locale = "zh-rCN", showBackground = true)
@Preview(name = "Entry card - Large text", widthDp = 320, fontScale = 1.5f, showBackground = true)
@Composable
private fun EntryCardLongTitlePreview() {
    // 用窄屏和放大字体复现长标题与状态标签争抢宽度的场景。
    AppTheme(dynamicColor = false) {
        Column(modifier = Modifier.padding(16.dp)) {
            EntryCard(
                entry = WorldBookEntryListItem(
                    id = 1L,
                    name = "核心规则-角色创建环节补充修正",
                    keywords = emptyList(),
                    strategy = WorldBookStrategy.Constant,
                    order = 20,
                    depth = 4,
                ),
                onClick = {},
                onToggleDisabled = {},
            )
        }
    }
}
