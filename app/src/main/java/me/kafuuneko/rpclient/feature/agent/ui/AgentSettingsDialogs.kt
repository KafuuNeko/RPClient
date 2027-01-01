@file:OptIn(ExperimentalLayoutApi::class)

package me.kafuuneko.rpclient.feature.agent.ui

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Diversity3
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agent.model.AgentDialogState
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneChange
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneConfirmation
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneDomain
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneRevisionItem
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneRow
import me.kafuuneko.rpclient.feature.agent.model.AgentSceneSection
import me.kafuuneko.rpclient.feature.agent.model.AgentUiAction
import me.kafuuneko.rpclient.feature.agent.model.AgentUiState
import me.kafuuneko.rpclient.libs.agent.model.SceneHistoryAction
import me.kafuuneko.rpclient.ui.dialog.AppConfirmDialog
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.dialog.dialogButtonColors
import me.kafuuneko.rpclient.ui.dialog.dialogControlColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
import me.kafuuneko.rpclient.ui.widgets.RpMetaPill
import me.kafuuneko.rpclient.ui.widgets.RpSegmentedTabs
import me.kafuuneko.rpclient.ui.widgets.draggableLazyListScrollIndicator
import me.kafuuneko.rpclient.ui.widgets.draggableScrollIndicator

/** 剧情状态弹窗的分段页签，隔离当前快照与近期修订记录。 */
private enum class SceneDialogTab {
    Current,

    History,
}

private val SCENE_DIALOG_CONTENT_MAX_HEIGHT = 420.dp
private const val MAX_INLINE_BADGE_WIDTH_RATIO = 0.38f

/**
 * 展示单聊和群聊设置页的剧情状态弹窗。
 *
 * @param state 当前页面持有的展示状态。
 * @param emit 将用户操作交回页面处理的回调。
 */
@Composable
fun AgentSettingsDialogHost(
    state: AgentUiState,
    emit: (AgentUiAction) -> Unit,
) {
    val dialog = state.dialog as? AgentDialogState.Scene ?: return
    AgentSceneStateDialog(state = state, emit = emit)
    dialog.confirmation?.let { confirmation ->
        AgentSceneConfirmationDialog(confirmation = confirmation, emit = emit)
    }
}

/**
 * 展示结构化剧情状态快照、近期修订差异与撤销入口。
 *
 * - 当存在历史修订时通过分段页签隔离当前状态与修订记录，避免单一滚动区过长。
 * - 方向操作并排放置，滚动历史时始终保留底部入口。
 *
 * @param state 当前页面持有的 Agent 展示状态。
 * @param emit 将用户操作交回页面处理的回调。
 */
@Composable
private fun AgentSceneStateDialog(
    state: AgentUiState,
    emit: (AgentUiAction) -> Unit,
    initialTab: SceneDialogTab = SceneDialogTab.Current,
) {
    val errorRes = (state.dialog as? AgentDialogState.Scene)?.error
    val hasHistory = state.sceneHistory.isNotEmpty()
    var selectedTab by rememberSaveable { mutableStateOf(initialTab) }
    val activeTab = if (hasHistory) selectedTab else SceneDialogTab.Current
    // 两个页签维护独立滚动位置，来回核对当前状态与修订记录时无需重新翻找。
    val currentScrollState = key(state.sceneRevision) { rememberScrollState() }
    val historyListState = key(state.sceneRevision) { rememberLazyListState() }
    val changeScene: (SceneHistoryAction) -> Unit = { action ->
        emit(AgentUiAction.ChangeScene(action = action, expectedRevision = state.sceneRevision))
    }

    // 复用公共弹窗容器与头部样式，内部自行固定分段页签与底栏操作区，让长内容独立滚动。
    AppDialogScaffold(
        onDismissRequest = { emit(AgentUiAction.DismissSettingsDialog) },
        title = stringResource(R.string.agent_scene_title),
        subtitle = stringResource(R.string.agent_scene_revision, state.sceneRevision),
        subtitleMaxLines = 1,
        badgeIcon = Icons.Rounded.AutoStories,
        compactHeader = true,
        scrollableContent = false,
        onConfirm = null,
        onDismiss = null,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .widthIn(max = 520.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 错误提示固定在顶部，撤销冲突后用户可立即看到反馈。
            errorRes?.let { resId ->
                AgentSceneErrorBanner(errorRes = resId)
            }
            if (hasHistory) {
                RpSegmentedTabs(
                    tabs = SceneDialogTab.entries,
                    selectedTab = activeTab,
                    onTabSelected = { tab -> selectedTab = tab },
                    tabLabel = { tab ->
                        stringResource(
                            id = when (tab) {
                                SceneDialogTab.Current -> R.string.agent_scene_current
                                SceneDialogTab.History -> R.string.agent_scene_history
                            },
                        )
                    },
                )
            }
            val viewport = Modifier.weight(weight = 1f, fill = false).fillMaxWidth()
            when (activeTab) {
                SceneDialogTab.Current -> AgentSceneScrollViewport(
                    scrollState = currentScrollState,
                    modifier = viewport,
                ) {
                    AgentSceneSnapshotTab(state = state)
                }

                SceneDialogTab.History -> AgentSceneHistoryTab(
                    sceneHistory = state.sceneHistory,
                    listState = historyListState,
                    hasMore = state.hasMoreSceneHistory,
                    onLoadMore = { emit(AgentUiAction.LoadMoreSceneHistory) },
                    onRestore = { changeScene(SceneHistoryAction.Restore(it)) },
                    modifier = viewport,
                )
            }
            AgentSceneDialogFooter(
                showHistoryActions = hasHistory,
                canUndo = state.canUndoScene,
                canRedo = state.canRedoScene,
                onChange = changeScene,
                onClose = { emit(AgentUiAction.DismissSettingsDialog) },
            )
        }
    }
}

/** 渲染带动态上下边缘细线的可滚动内容视口，明确指示可滚动边界并避免滚动条遮挡文本。 */
@Composable
private fun AgentSceneScrollViewport(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isScrollable = scrollState.maxValue > 0
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    // 仅在内容溢出视口时显示上下分隔线与右侧滚动条预留边距，短内容保持与外框齐平。
    Column(modifier = modifier) {
        if (scrollState.canScrollBackward) {
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        }
        Column(
            modifier = Modifier
                .weight(weight = 1f, fill = false)
                .fillMaxWidth()
                .heightIn(max = SCENE_DIALOG_CONTENT_MAX_HEIGHT)
                .draggableScrollIndicator(scrollState)
                .verticalScroll(scrollState)
                .padding(
                    end = if (isScrollable) 8.dp else 0.dp,
                    top = 2.dp,
                    bottom = 2.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
        if (scrollState.canScrollForward) {
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        }
    }
}

/** 渲染撤销冲突或状态异常的错误横幅。 */
@Composable
private fun AgentSceneErrorBanner(@StringRes errorRes: Int) {
    // 独立错误表面包裹警示图标与文案，确保在深浅及半透明弹窗下清晰可辨。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
        border = BorderStroke(
            width = 0.75.dp,
            color = MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(errorRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 渲染当前剧情快照页签：置顶场景概览、分领域结构化卡片与可展开原始 JSON。 */
@Composable
private fun AgentSceneSnapshotTab(state: AgentUiState) {
    var showRaw by rememberSaveable { mutableStateOf(false) }
    if (state.sceneSections.isEmpty()) {
        AgentSceneEmptyCard()
    } else {
        // 将地点与时间归入顶部场景概览卡，其余领域按各自数据结构独立渲染。
        val contextSections = state.sceneSections.filter { section ->
            section.domain == AgentSceneDomain.Location || section.domain == AgentSceneDomain.Time
        }
        val otherSections = state.sceneSections.filterNot { section ->
            section.domain == AgentSceneDomain.Location || section.domain == AgentSceneDomain.Time
        }
        if (contextSections.isNotEmpty()) {
            AgentSceneContextCard(sections = contextSections)
        }
        otherSections.forEach { section ->
            AgentSceneDomainCard(section = section)
        }
    }
    // 原始快照仅在玩家主动展开后展示，保留划词复制能力而不干扰主视图阅读。
    if (state.sceneFormatted.isNotBlank()) {
        AgentSceneRawJsonCard(
            formattedJson = state.sceneFormatted,
            expanded = showRaw,
            onToggle = { showRaw = !showRaw },
        )
    }
}

/** 渲染空剧情状态引导卡片。 */
@Composable
private fun AgentSceneEmptyCard() {
    // 居中展示图标徽章与空态提示，避免弹窗内容区显得突兀空白。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
        border = BorderStroke(
            width = 0.75.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RpIconBubble(
                icon = Icons.Rounded.AutoStories,
                size = 44.dp,
            )
            Text(
                text = stringResource(R.string.agent_scene_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 合并展示地点与时间等顶部场景背景信息，长文本保持全宽自然换行。 */
@Composable
private fun AgentSceneContextCard(sections: List<AgentSceneSection>) {
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f),
        border = BorderStroke(
            width = 0.75.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 按顺序展示地点与时间，两者同时存在时以细线分隔。
            sections.forEachIndexed { index, section ->
                if (index > 0) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = sceneDomainIcon(section.domain),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = stringResource(section.titleRes),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    section.rows.forEach { row ->
                        Text(
                            text = row.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            lineHeight = 20.sp,
                        )
                    }
                }
            }
        }
    }
}

/** 按领域类型渲染单个剧情分区卡片，隔离不同数据形态的排版策略。 */
@Composable
private fun AgentSceneDomainCard(section: AgentSceneSection) {
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
        border = BorderStroke(
            width = 0.75.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 卡片头包含领域图标、标题及条目数量计数徽标。
            AgentSceneDomainHeader(
                icon = sceneDomainIcon(section.domain),
                title = stringResource(section.titleRes),
                count = section.rows.size,
            )
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
            )
            when (section.domain) {
                AgentSceneDomain.PresentCharacters -> AgentSceneCharacterFlow(rows = section.rows)
                AgentSceneDomain.Inventory -> AgentSceneSeparatedRows(rows = section.rows) { row ->
                    AgentSceneInventoryRow(row = row)
                }

                AgentSceneDomain.Goals -> AgentSceneSeparatedRows(rows = section.rows) { row ->
                    AgentSceneGoalRow(row = row)
                }

                AgentSceneDomain.Relationships,
                AgentSceneDomain.Attributes,
                AgentSceneDomain.Custom,
                AgentSceneDomain.Location,
                AgentSceneDomain.Time -> AgentSceneSeparatedRows(rows = section.rows) { row ->
                    AgentSceneKeyValueRow(row = row)
                }
            }
        }
    }
}

/** 渲染领域卡片顶部标题栏，多条目时附带轻量计数徽标。 */
@Composable
private fun AgentSceneDomainHeader(
    icon: ImageVector,
    title: String,
    count: Int,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (count > 1) {
            AgentSceneCountBadge(count = count)
        }
    }
}

/** 以流式标签排列在场角色名称，减少多名角色占用的纵向高度。 */
@Composable
private fun AgentSceneCharacterFlow(rows: List<AgentSceneRow>) {
    // 使用自动换行胶囊展示角色名，多名角色并列时无需逐行堆叠。
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        rows.forEach { row ->
            AppSurface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.58f),
                border = BorderStroke(
                    width = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                ),
            ) {
                Text(
                    text = row.title,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

/** 在多条记录之间自动插入轻量分隔线，确保每条物品、目标或属性清晰归组。 */
@Composable
private fun AgentSceneSeparatedRows(
    rows: List<AgentSceneRow>,
    itemContent: @Composable (AgentSceneRow) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        rows.forEachIndexed { index, row ->
            if (index > 0) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f),
                )
            }
            itemContent(row)
        }
    }
}

/** 渲染随身物品条目：名称与数量自适应并排，持有者、装备态与备注分层展示。 */
@Composable
private fun AgentSceneInventoryRow(row: AgentSceneRow) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (row.badge.isNotBlank()) {
            AdaptiveTitleBadgeRow(
                preferStacked = row.badge.contains('\n'),
                title = {
                    Text(
                        text = row.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        lineHeight = 20.sp,
                    )
                },
                badge = {
                    AgentSceneValueBadge(text = row.badge, emphasized = true)
                },
            )
        } else {
            Text(
                text = row.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 20.sp,
            )
        }
        // 持有者与装备态以弱化元信息胶囊并排折叠，不与备注长文混排。
        if (row.owner != null || row.equipped != null) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                row.owner?.let { owner ->
                    RpMetaPill(text = stringResource(R.string.agent_inventory_owner, owner))
                }
                row.equipped?.let { equipped ->
                    AgentSceneEquippedPill(equipped = equipped)
                }
            }
        }
        if (row.notes.isNotBlank()) {
            Text(
                text = row.notes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp,
            )
        }
    }
}

/** 渲染当前目标条目：长状态说明自动换至标题下方，避免挤压目标标题。 */
@Composable
private fun AgentSceneGoalRow(row: AgentSceneRow) {
    // 标题与状态采用自适应排版，备注信息弱化置于底部。
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (row.badge.isNotBlank()) {
            AdaptiveTitleBadgeRow(
                preferStacked = row.badge.contains('\n'),
                title = {
                    Text(
                        text = row.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        lineHeight = 20.sp,
                    )
                },
                badge = {
                    AgentSceneValueBadge(text = row.badge, emphasized = false)
                },
            )
        } else {
            Text(
                text = row.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 20.sp,
            )
        }
        if (row.notes.isNotBlank()) {
            Text(
                text = row.notes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp,
            )
        }
    }
}

/** 渲染人物关系、属性与自定义字段条目：短键值并排对齐，长描述或嵌套路径自动上下排布。 */
@Composable
private fun AgentSceneKeyValueRow(row: AgentSceneRow) {
    // 无独立值（如损坏快照回退文本）时直接全宽展示正文。
    if (row.badge.isBlank()) {
        Text(
            text = row.title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            lineHeight = 20.sp,
        )
        return
    }
    // 键值均存在时根据单行宽度自动在左右对齐与上下堆叠间切换。
    AdaptiveKeyValueRow(
        preferStacked = row.title.contains('\n') || row.badge.contains('\n'),
        label = {
            Text(
                text = row.title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp,
            )
        },
        value = {
            Text(
                text = row.badge,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 20.sp,
            )
        },
    )
}

/** 渲染遵循弹窗透明度的数量或状态徽标，长状态文本支持多行自然折行。 */
@Composable
private fun AgentSceneValueBadge(
    text: String,
    emphasized: Boolean,
) {
    // 强调态用于物品数量等主属性，普通态用于目标状态，均经 AppSurface 跟随弹窗透明度。
    val containerColor = if (emphasized) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
    }
    val contentColor = if (emphasized) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    AppSurface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
            color = contentColor,
            lineHeight = 17.sp,
        )
    }
}

/** 渲染装备状态标签，已装备使用主色轻高亮以区别于未装备态。 */
@Composable
private fun AgentSceneEquippedPill(equipped: Boolean) {
    // 通过容器色调区分已装备与未装备状态，保持单行紧凑展示。
    val containerColor = if (equipped) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.48f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.60f)
    }
    val contentColor = if (equipped) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    AppSurface(
        shape = RoundedCornerShape(9.dp),
        color = containerColor,
    ) {
        Text(
            text = stringResource(if (equipped) R.string.agent_equipped else R.string.agent_unequipped),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (equipped) FontWeight.Medium else FontWeight.Normal,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 渲染轻量数字计数徽标。 */
@Composable
private fun AgentSceneCountBadge(count: Int) {
    AppSurface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.70f),
    ) {
        Text(
            text = count.toString(),
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 渲染可折叠原始 JSON 快照卡片，展开后支持等宽显示与划词复制。 */
@Composable
private fun AgentSceneRawJsonCard(
    formattedJson: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.26f),
        border = BorderStroke(
            width = 0.75.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
        ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 整行可点击切换展开态，与消息卡片折叠交互保持一致。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 13.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DataObject,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.agent_raw_json),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) {
                        Icons.Rounded.KeyboardArrowUp
                    } else {
                        Icons.Rounded.KeyboardArrowDown
                    },
                    contentDescription = stringResource(
                        if (expanded) R.string.agent_collapse else R.string.agent_expand,
                    ),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
                    )
                    SelectionContainer {
                        Text(
                            text = formattedJson,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 18.sp,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

/** 复用修订差异样式，预览本次确认后会生效的变更。 */
@Composable
private fun AgentSceneConfirmationDialog(
    confirmation: AgentSceneConfirmation,
    emit: (AgentUiAction) -> Unit,
) {
    val title = when (val action = confirmation.action) {
        SceneHistoryAction.Undo -> stringResource(R.string.agent_undo_scene)
        SceneHistoryAction.Redo -> stringResource(R.string.agent_redo_scene)
        is SceneHistoryAction.Restore -> stringResource(
            R.string.agent_scene_restore_title,
            action.revision
        )
    }
    // 等待任务与剧情变更只确认一次，取消后保留原页签及滚动位置。
    val warning = if (confirmation.waitingInvocationId != null) {
        stringResource(R.string.agent_scene_cancel_waiting)
    } else null
    AppConfirmDialog(
        onDismissRequest = { emit(AgentUiAction.DismissSceneConfirmation) },
        title = title,
        badgeIcon = Icons.Rounded.Restore,
        message = warning,
        onConfirm = { emit(AgentUiAction.ConfirmSceneChange) },
    ) {
        AgentSceneScrollViewport(scrollState = rememberScrollState()) {
            confirmation.changes.forEach { change ->
                AgentSceneChangeItem(change = change)
            }
        }
    }
}

/** 按需加载保留窗口内的历史，长列表只组合可见的修订卡片。 */
@Composable
private fun AgentSceneHistoryTab(
    sceneHistory: List<AgentSceneRevisionItem>,
    listState: LazyListState,
    hasMore: Boolean,
    onLoadMore: () -> Unit,
    onRestore: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier
            .heightIn(max = SCENE_DIALOG_CONTENT_MAX_HEIGHT)
            .draggableLazyListScrollIndicator(listState),
        state = listState,
        contentPadding = PaddingValues(end = 8.dp, top = 2.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 分页追加时以修订号保持已读卡片的位置。
        items(items = sceneHistory, key = { it.revision }) { revision ->
            AgentSceneRevisionCard(revision = revision, onRestore = onRestore)
        }
        if (hasMore) {
            item {
                TextButton(onClick = onLoadMore, modifier = Modifier.fillMaxWidth()) {
                    Text(text = stringResource(R.string.content_search_more))
                }
            }
        }
    }
}

/** 渲染单次修订记录卡片，仅在目标快照与当前内容不同时提供恢复操作。 */
@Composable
private fun AgentSceneRevisionCard(
    revision: AgentSceneRevisionItem,
    onRestore: (Long) -> Unit,
) {
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
        border = BorderStroke(
            width = 0.75.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp)
                .padding(top = if (revision.canRestore) 2.dp else 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 恢复按钮自带最小触控高度，紧凑标题行与只读修订保持相近的视觉间距。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.agent_scene_revision, revision.revision),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(weight = 1f, fill = false),
                    )
                    if (revision.changes.isNotEmpty()) {
                        AgentSceneCountBadge(count = revision.changes.size)
                    }
                }
                if (revision.canRestore) {
                    TextButton(
                        onClick = { onRestore(revision.revision) },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        Text(text = stringResource(R.string.agent_scene_restore))
                    }
                }
            }
            if (revision.changes.isEmpty()) {
                Text(
                    text = "—",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                // 每条变更以细分隔线隔开，长文差异不互相粘连。
                revision.changes.forEachIndexed { index, change ->
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(
                            alpha = if (index == 0) 0.30f else 0.22f,
                        ),
                    )
                    AgentSceneChangeItem(change = change)
                }
            }
        }
    }
}

/** 渲染单条键级或记录级变更，相同键名仅展示一次标题以避免重复噪音。 */
@Composable
private fun AgentSceneChangeItem(change: AgentSceneChange) {
    val before = change.before
    val after = change.after
    val isNamedEntry = change.domainKind != AgentSceneDomain.Location &&
        change.domainKind != AgentSceneDomain.Time &&
        change.domainKind != AgentSceneDomain.PresentCharacters
    val beforeDetail = before?.let { row -> formatSceneRowDetail(row = row, includeTitle = false) }
    val afterDetail = after?.let { row -> formatSceneRowDetail(row = row, includeTitle = false) }
    // 键值与记录型变更且标题一致（或单侧含明细）时提取共享标题，仅对比真正变化的值。
    val sharedEntryTitle = when {
        !isNamedEntry -> null
        before != null && after != null && before.title == after.title -> after.title
        before == null && after != null && !afterDetail.isNullOrBlank() -> after.title
        after == null && before != null && !beforeDetail.isNullOrBlank() -> before.title
        else -> null
    }
    val removedText = before?.let { row ->
        if (sharedEntryTitle != null) {
            beforeDetail.orEmpty().ifBlank { "—" }
        } else {
            formatSceneRowDetail(row = row, includeTitle = true).ifBlank { "—" }
        }
    }
    val addedText = after?.let { row ->
        if (sharedEntryTitle != null) {
            afterDetail.orEmpty().ifBlank { "—" }
        } else {
            formatSceneRowDetail(row = row, includeTitle = true).ifBlank { "—" }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        AppSurface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.44f),
        ) {
            Text(
                text = stringResource(change.domain),
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        if (sharedEntryTitle != null) {
            Text(
                text = sharedEntryTitle,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 18.sp,
            )
        }
        removedText?.let { text ->
            AgentSceneDiffLine(symbol = "−", text = text, removed = true)
        }
        addedText?.let { text ->
            AgentSceneDiffLine(symbol = "+", text = text, removed = false)
        }
    }
}

/** 渲染单行增删差异文本，删除行弱化带删除线，新增行保持高可读性。 */
@Composable
private fun AgentSceneDiffLine(
    symbol: String,
    text: String,
    removed: Boolean,
) {
    // 删除项以错误色弱化并加删除线，新增或更新后内容以醒目色标示。
    val accentColor = if (removed) {
        MaterialTheme.colorScheme.error
    } else {
        AccentEmeraldColor
    }
    val textColor = if (removed) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        AppSurface(
            modifier = Modifier
                .padding(top = 1.dp)
                .size(18.dp),
            shape = RoundedCornerShape(5.dp),
            color = accentColor.copy(alpha = 0.16f),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = symbol,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = accentColor,
                )
            }
        }
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = textColor,
            textDecoration = if (removed) TextDecoration.LineThrough else TextDecoration.None,
            lineHeight = 18.sp,
        )
    }
}

/** 将剧情条目的可展示字段拼接为紧凑摘要，供修订差异行复用。 */
@Composable
private fun formatSceneRowDetail(
    row: AgentSceneRow,
    includeTitle: Boolean,
): String {
    val parts = buildList {
        if (includeTitle && row.title.isNotBlank()) add(row.title)
        if (row.badge.isNotBlank()) add(row.badge)
        row.owner?.takeIf(String::isNotBlank)?.let { owner ->
            add(stringResource(R.string.agent_inventory_owner, owner))
        }
        row.equipped?.let { equipped ->
            add(stringResource(if (equipped) R.string.agent_equipped else R.string.agent_unequipped))
        }
        if (row.notes.isNotBlank()) add(row.notes)
    }
    return parts.joinToString(" · ")
}

/** 底部方向操作始终等宽，避免到达历史端点时关闭按钮跳动。 */
@Composable
private fun AgentSceneDialogFooter(
    showHistoryActions: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onChange: (SceneHistoryAction) -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 空会话只保留关闭入口，存在修订时用同一行展示两个方向。
        if (showHistoryActions) {
            SceneHistoryActions(canUndo = canUndo, canRedo = canRedo, onChange = onChange)
        }
        FilledTonalButton(
            onClick = onClose,
            modifier = Modifier.fillMaxWidth().height(46.dp),
            shape = RoundedCornerShape(16.dp),
            colors = dialogButtonColors(ButtonDefaults.filledTonalButtonColors()),
        ) {
            Text(
                text = stringResource(R.string.close),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** 两个方向使用一致的排版。窄屏优先保留完整文字，大字号下仅展示带无障碍名称的图标。 */
@Composable
private fun SceneHistoryActions(
    canUndo: Boolean,
    canRedo: Boolean,
    onChange: (SceneHistoryAction) -> Unit,
) {
    val undo = stringResource(R.string.agent_undo_scene)
    val redo = stringResource(R.string.agent_redo_scene)
    val style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // 扣除两按钮间距和水平内边距，按较长的译文决定是否容纳图标。
        val available = (maxWidth - 10.dp) / 2 - 16.dp
        val width = maxOf(
            measurer.measure(text = undo, style = style).size.width,
            measurer.measure(text = redo, style = style).size.width,
        )
        val density = LocalDensity.current
        val showLabel = width <= with(density) { available.roundToPx() }
        val showIcon = !showLabel || width <= with(density) { (available - 24.dp).roundToPx() }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SceneHistoryButton(
                icon = Icons.AutoMirrored.Rounded.Undo,
                label = undo,
                showLabel = showLabel,
                showIcon = showIcon,
                enabled = canUndo,
                onClick = { onChange(SceneHistoryAction.Undo) },
                modifier = Modifier.weight(1f),
            )
            SceneHistoryButton(
                icon = Icons.AutoMirrored.Rounded.Redo,
                label = redo,
                showLabel = showLabel,
                showIcon = showIcon,
                enabled = canRedo,
                onClick = { onChange(SceneHistoryAction.Redo) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 描边沿用弹窗透明度设置，禁用状态使用弱化的中性色。 */
@Composable
private fun SceneHistoryButton(
    icon: ImageVector,
    label: String,
    showLabel: Boolean,
    showIcon: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val border = if (enabled) colors.primary.copy(alpha = 0.45f) else colors.outlineVariant
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 46.dp),
        shape = RoundedCornerShape(16.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        colors = dialogButtonColors(
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.primary),
            fadedContentColor = colors.primary,
        ),
        border = BorderStroke(width = 1.dp, color = dialogControlColor(border)),
    ) {
        // 图标与文字只提供一份无障碍名称。
        if (showIcon) {
            Icon(
                imageVector = icon,
                contentDescription = label.takeUnless { showLabel },
                modifier = Modifier.size(18.dp),
            )
        }
        if (showIcon && showLabel) Spacer(modifier = Modifier.width(6.dp))
        if (showLabel) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

/**
 * 自适应键值排版：键名与值单行均可容纳时左右对齐，否则自动转为上下堆叠全宽排布。
 *
 * 避免长描述值（如自定义场景状态或人物关系）在窄屏下将左侧键名挤压成逐字换行。
 */
@Composable
private fun AdaptiveKeyValueRow(
    preferStacked: Boolean,
    horizontalGap: Dp = 12.dp,
    verticalGap: Dp = 4.dp,
    label: @Composable () -> Unit,
    value: @Composable () -> Unit,
) {
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            label()
            value()
        },
    ) { measurables, constraints ->
        val maxWidth = constraints.maxWidth
        val horizontalGapPx = horizontalGap.roundToPx()
        val verticalGapPx = verticalGap.roundToPx()
        val labelMeasurable = measurables[0]
        val valueMeasurable = measurables[1]
        // 先检查单行固有总宽，只有完全不会触发折行挤压时才并排展示。
        val labelIntrinsic = labelMeasurable.maxIntrinsicWidth(Constraints.Infinity)
        val valueIntrinsic = valueMeasurable.maxIntrinsicWidth(Constraints.Infinity)
        val canInline = !preferStacked &&
            maxWidth != Constraints.Infinity &&
            labelIntrinsic.toLong() + horizontalGapPx + valueIntrinsic <= maxWidth.toLong()
        if (canInline) {
            val labelPlaceable = labelMeasurable.measure(
                Constraints(minWidth = 0, maxWidth = labelIntrinsic.coerceAtMost(maxWidth)),
            )
            val remainingWidth =
                (maxWidth - labelPlaceable.width - horizontalGapPx).coerceAtLeast(0)
            val valuePlaceable = valueMeasurable.measure(
                Constraints(minWidth = 0, maxWidth = remainingWidth),
            )
            val rowHeight = maxOf(labelPlaceable.height, valuePlaceable.height)
            layout(width = maxWidth, height = rowHeight) {
                labelPlaceable.placeRelative(x = 0, y = (rowHeight - labelPlaceable.height) / 2)
                valuePlaceable.placeRelative(
                    x = (maxWidth - valuePlaceable.width).coerceAtLeast(
                        labelPlaceable.width + horizontalGapPx,
                    ),
                    y = (rowHeight - valuePlaceable.height) / 2,
                )
            }
        } else {
            val loose = Constraints(minWidth = 0, maxWidth = maxWidth)
            val labelPlaceable = labelMeasurable.measure(loose)
            val valuePlaceable = valueMeasurable.measure(loose)
            val totalWidth = if (maxWidth == Constraints.Infinity) {
                maxOf(labelPlaceable.width, valuePlaceable.width)
            } else {
                maxWidth
            }
            val totalHeight = labelPlaceable.height + verticalGapPx + valuePlaceable.height
            layout(width = totalWidth, height = totalHeight) {
                labelPlaceable.placeRelative(x = 0, y = 0)
                valuePlaceable.placeRelative(x = 0, y = labelPlaceable.height + verticalGapPx)
            }
        }
    }
}

/**
 * 自适应标题与状态徽标排版：短徽标保留在右侧对齐，偏长或含换行的状态自动换行至标题下方。
 */
@Composable
private fun AdaptiveTitleBadgeRow(
    preferStacked: Boolean,
    horizontalGap: Dp = 8.dp,
    verticalGap: Dp = 6.dp,
    title: @Composable () -> Unit,
    badge: @Composable () -> Unit,
) {
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            title()
            badge()
        },
    ) { measurables, constraints ->
        val maxWidth = constraints.maxWidth
        val horizontalGapPx = horizontalGap.roundToPx()
        val verticalGapPx = verticalGap.roundToPx()
        val titleMeasurable = measurables[0]
        val badgeMeasurable = measurables[1]
        val loose = Constraints(minWidth = 0, maxWidth = maxWidth)
        val badgePlaceable = badgeMeasurable.measure(loose)
        // 徽标过宽且无法与标题单行共存时改为上下堆叠，保证标题至少保留主体宽度。
        val maxInlineBadgeWidth = (maxWidth * MAX_INLINE_BADGE_WIDTH_RATIO).toInt()
        val titleIntrinsic = titleMeasurable.maxIntrinsicWidth(Constraints.Infinity)
        val canInline = !preferStacked &&
            maxWidth != Constraints.Infinity &&
            (
                badgePlaceable.width <= maxInlineBadgeWidth ||
                    titleIntrinsic.toLong() + horizontalGapPx + badgePlaceable.width <= maxWidth.toLong()
                )
        if (canInline) {
            val titleMaxWidth = (maxWidth - horizontalGapPx - badgePlaceable.width).coerceAtLeast(0)
            val titlePlaceable = titleMeasurable.measure(
                Constraints(minWidth = 0, maxWidth = titleMaxWidth),
            )
            val rowHeight = maxOf(titlePlaceable.height, badgePlaceable.height)
            layout(width = maxWidth, height = rowHeight) {
                titlePlaceable.placeRelative(x = 0, y = (rowHeight - titlePlaceable.height) / 2)
                badgePlaceable.placeRelative(
                    x = (maxWidth - badgePlaceable.width).coerceAtLeast(
                        titlePlaceable.width + horizontalGapPx,
                    ),
                    y = (rowHeight - badgePlaceable.height) / 2,
                )
            }
        } else {
            val titlePlaceable = titleMeasurable.measure(loose)
            val totalWidth = if (maxWidth == Constraints.Infinity) {
                maxOf(titlePlaceable.width, badgePlaceable.width)
            } else {
                maxWidth
            }
            val totalHeight = titlePlaceable.height + verticalGapPx + badgePlaceable.height
            layout(width = totalWidth, height = totalHeight) {
                titlePlaceable.placeRelative(x = 0, y = 0)
                badgePlaceable.placeRelative(x = 0, y = titlePlaceable.height + verticalGapPx)
            }
        }
    }
}

/** 映射固定剧情领域对应的 Material 图标。 */
private fun sceneDomainIcon(domain: AgentSceneDomain): ImageVector = when (domain) {
    AgentSceneDomain.Location -> Icons.Rounded.Place
    AgentSceneDomain.Time -> Icons.Rounded.Schedule
    AgentSceneDomain.PresentCharacters -> Icons.Rounded.Groups
    AgentSceneDomain.Relationships -> Icons.Rounded.Diversity3
    AgentSceneDomain.Inventory -> Icons.Rounded.Inventory2
    AgentSceneDomain.Goals -> Icons.Rounded.Flag
    AgentSceneDomain.Attributes -> Icons.Rounded.Tune
    AgentSceneDomain.Custom -> Icons.Rounded.Extension
}

@Preview(name = "Scene Dialog - Dark Long Values", showBackground = true, widthDp = 360)
@Composable
private fun AgentSceneStateDialogDarkPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        AgentSceneStateDialog(
            state = previewSceneState(),
            emit = {},
        )
    }
}

@Preview(name = "Scene Dialog - Light", showBackground = true, widthDp = 360)
@Composable
private fun AgentSceneStateDialogLightPreview() {
    AppTheme(darkTheme = false, dynamicColor = false) {
        AgentSceneStateDialog(
            state = previewSceneState(),
            emit = {},
        )
    }
}

@Preview(name = "Scene Dialog - History Dark", showBackground = true, widthDp = 360)
@Composable
private fun AgentSceneStateDialogHistoryPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        AgentSceneStateDialog(
            state = previewSceneState(),
            emit = {},
            initialTab = SceneDialogTab.History,
        )
    }
}

@Preview(name = "Scene Dialog - Empty", showBackground = true, widthDp = 360)
@Composable
private fun AgentSceneStateDialogEmptyPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        AgentSceneStateDialog(
            state = AgentUiState(
                enabled = true,
                dialog = AgentDialogState.Scene(),
                sceneRevision = 0,
                canUndoScene = false,
            ),
            emit = {},
        )
    }
}

private fun previewSceneState(): AgentUiState {
    // 覆盖地点时间、角色列表、物品、属性、嵌套长文本与修订记录，验证窄屏无挤压效果。
    return AgentUiState(
        enabled = true,
        dialog = AgentDialogState.Scene(),
        sceneRevision = 2,
        canUndoScene = true,
        sceneSections = listOf(
            AgentSceneSection(
                titleRes = R.string.agent_location,
                rows = listOf(AgentSceneRow(key = "location", title = "废弃教学楼三层楼梯间")),
                domain = AgentSceneDomain.Location,
            ),
            AgentSceneSection(
                titleRes = R.string.agent_time,
                rows = listOf(AgentSceneRow(key = "time", title = "深夜 23:40")),
                domain = AgentSceneDomain.Time,
            ),
            AgentSceneSection(
                titleRes = R.string.agent_present_characters,
                rows = listOf(
                    AgentSceneRow(key = "林雾", title = "林雾"),
                    AgentSceneRow(key = "陈默", title = "陈默"),
                ),
                domain = AgentSceneDomain.PresentCharacters,
            ),
            AgentSceneSection(
                titleRes = R.string.agent_inventory,
                rows = listOf(
                    AgentSceneRow(
                        key = "flashlight",
                        title = "黄铜应急手电筒",
                        badge = "×1",
                        owner = "林雾",
                        equipped = true,
                        notes = "电量偏低，光束偶尔闪烁",
                    ),
                ),
                domain = AgentSceneDomain.Inventory,
            ),
            AgentSceneSection(
                titleRes = R.string.agent_attributes,
                rows = listOf(
                    AgentSceneRow(key = "hp", title = "体力", badge = "85/100"),
                    AgentSceneRow(
                        key = "status",
                        title = "状态",
                        badge = "屏住呼吸贴墙观察，随时准备撤往四楼",
                    ),
                ),
                domain = AgentSceneDomain.Attributes,
            ),
            AgentSceneSection(
                titleRes = R.string.agent_custom,
                rows = listOf(
                    AgentSceneRow(
                        key = "stairwell/light",
                        title = "stairwell › light",
                        badge = "声控灯忽明忽暗，转角几乎全黑",
                    ),
                    AgentSceneRow(
                        key = "stairwell/sound",
                        title = "stairwell › sound",
                        badge = "身后有脚步声停在下一层，未继续上行",
                    ),
                ),
                domain = AgentSceneDomain.Custom,
            ),
        ),
        sceneFormatted = """
        {
          "location": "废弃教学楼三层楼梯间",
          "custom": {
            "stairwell": {
              "light": "声控灯忽明忽暗，转角几乎全黑",
              "sound": "身后有脚步声停在下一层，未继续上行"
            }
          }
        }
    """.trimIndent(),
        sceneHistory = listOf(
            AgentSceneRevisionItem(
                revision = 1,
                canRestore = true,
                changes = listOf(
                    AgentSceneChange(
                        domain = R.string.agent_custom,
                        before = AgentSceneRow(
                            key = "stairwell/sound",
                            title = "stairwell › sound",
                            badge = "楼下传来急促的脚步声",
                        ),
                        after = AgentSceneRow(
                            key = "stairwell/sound",
                            title = "stairwell › sound",
                            badge = "身后有脚步声停在下一层，未继续上行",
                        ),
                        domainKind = AgentSceneDomain.Custom,
                    ),
                    AgentSceneChange(
                        domain = R.string.agent_location,
                        before = AgentSceneRow(key = "location", title = "教学楼二层走廊"),
                        after = AgentSceneRow(key = "location", title = "废弃教学楼三层楼梯间"),
                        domainKind = AgentSceneDomain.Location,
                    ),
                ),
            ),
        ),
    )
}
