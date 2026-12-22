package me.kafuuneko.rpclient.feature.memorycenter.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterContentState
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterFilterState
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterSettingsState
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterTab
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterTabCounts
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterUiIntent
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterUiState
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCharacterItem
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryConversationItem
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemorySingleChatGroup
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpSegmentedTabs
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor

/**
 * 展示角色、单聊与群聊三段式记忆目录及普通回复召回额度配置入口。
 *
 * @param state 页面及其弹窗的渲染状态
 * @param emit 提交目录页用户操作
 * @param avatars 角色主键到已解码头像缩略图的映射
 */
@Composable
fun MemoryCenterLayout(
    state: MemoryCenterUiState,
    emit: MemoryCenterUiIntent.() -> Unit,
    avatars: Map<Long, ImageBitmap> = emptyMap(),
) {
    // 退出过渡期继续渲染上一帧，避免 Activity 销毁前闪白。
    BackHandler(enabled = state is MemoryCenterUiState.Normal) {
        MemoryCenterUiIntent.Back.emit()
    }
    when (state) {
        MemoryCenterUiState.None -> Unit
        is MemoryCenterUiState.Finished -> MemoryCenterLayout(
            state = state.previous,
            emit = {},
            avatars = avatars,
        )

        is MemoryCenterUiState.Normal -> {
            NormalView(state = state, emit = emit, avatars = avatars)
            MemoryCenterDialogSwitch(
                dialog = state.dialog,
                settings = state.settings,
                emit = emit,
            )
        }
    }
}

@Composable
private fun NormalView(
    avatars: Map<Long, ImageBitmap>,
    state: MemoryCenterUiState.Normal,
    emit: MemoryCenterUiIntent.() -> Unit,
) {
    // 三个分页各自维护独立的滚动位置，切回后不丢失浏览进度。
    val characterListState = rememberLazyListState()
    val singleChatListState = rememberLazyListState()
    val groupChatListState = rememberLazyListState()
    val activeListState = when (state.selectedTab) {
        MemoryCenterTab.Characters -> characterListState
        MemoryCenterTab.SingleChats -> singleChatListState
        MemoryCenterTab.GroupChats -> groupChatListState
    }
    // 从角色卡片跳转并锁定单聊角色筛选时，回到单聊列表顶部以便立即看到筛选胶囊与结果。
    LaunchedEffect(state.selectedTab, state.filter.filterCharacterId) {
        if (state.selectedTab == MemoryCenterTab.SingleChats && state.filter.filterCharacterId != null) {
            singleChatListState.scrollToItem(0)
        }
    }
    // 仅对当前活动分页的可见角色与单聊解码头像，离开视口或切到群聊时及时释放。
    ViewportAvatarObserver(
        listState = activeListState,
        selectedTab = state.selectedTab,
        content = state.content,
        emit = emit,
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor()),
    ) {
        // 顶栏保持简洁，右侧将低频的普通回复召回额度配置收拢至独立弹窗入口。
        AppTopBar(
            title = stringResource(R.string.memory_center),
            onBack = { MemoryCenterUiIntent.Back.emit() },
            actions = {
                IconButton(onClick = { MemoryCenterUiIntent.OpenRecallLimits.emit() }) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = stringResource(R.string.memory_limits),
                        tint = if (state.settings.recallEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            },
        )
        // 顶部固定三段切换栏，确保角色入口始终一步直达，不被海量对话挤压。
        MemoryCenterTabs(
            selectedTab = state.selectedTab,
            counts = state.tabCounts,
            onSelect = { tab -> MemoryCenterUiIntent.SelectTab(tab).emit() },
        )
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
            memoryTabContent(
                state = state,
                avatars = avatars,
                emit = emit,
            )
        }
    }
}

@Composable
private fun MemoryCenterTabs(
    selectedTab: MemoryCenterTab,
    counts: MemoryCenterTabCounts,
    onSelect: (MemoryCenterTab) -> Unit,
) {
    // 使用应用统一圆角分段栏，宽屏等分，长译文或窄屏自动横向滚动。
    RpSegmentedTabs(
        tabs = MemoryCenterTab.entries,
        selectedTab = selectedTab,
        onTabSelected = onSelect,
        tabLabel = { tab ->
            when (tab) {
                MemoryCenterTab.Characters -> stringResource(
                    R.string.memory_tab_characters,
                    counts.characters,
                )

                MemoryCenterTab.SingleChats -> stringResource(
                    R.string.memory_tab_single_chats,
                    counts.singleChats,
                )

                MemoryCenterTab.GroupChats -> stringResource(
                    R.string.memory_tab_group_chats,
                    counts.groupChats,
                )
            }
        },
        modifier = Modifier.padding(start = 18.dp, top = 10.dp, end = 18.dp, bottom = 6.dp),
    )
}

@Composable
private fun ViewportAvatarObserver(
    listState: LazyListState,
    selectedTab: MemoryCenterTab,
    content: MemoryCenterContentState,
    emit: MemoryCenterUiIntent.() -> Unit,
) {
    // 建立列表项 Key 到角色主键的轻量映射，供视口监听器零 IO 推导待加载头像集合。
    val loaded = content as? MemoryCenterContentState.Loaded
    val keyToCharacterId = remember(selectedTab, loaded) {
        when (selectedTab) {
            MemoryCenterTab.Characters -> loaded?.characters.orEmpty()
                .associate { item -> characterItemKey(item.id) to item.id }

            MemoryCenterTab.SingleChats -> loaded?.singleChats.orEmpty()
                .filter { session -> session.characterId > 0L }
                .associate { session -> conversationItemKey(session.target) to session.characterId }

            MemoryCenterTab.GroupChats -> emptyMap()
        }
    }
    LaunchedEffect(listState, selectedTab, keyToCharacterId) {
        if (keyToCharacterId.isEmpty()) {
            MemoryCenterUiIntent.VisibleCharactersChanged(emptySet()).emit()
            return@LaunchedEffect
        }
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo
                .mapNotNullTo(mutableSetOf()) { itemInfo -> keyToCharacterId[itemInfo.key] }
        }
            .distinctUntilChanged()
            .collect { visibleIds ->
                MemoryCenterUiIntent.VisibleCharactersChanged(visibleIds).emit()
            }
    }
}

private fun LazyListScope.memoryTabContent(
    state: MemoryCenterUiState.Normal,
    avatars: Map<Long, ImageBitmap>,
    emit: MemoryCenterUiIntent.() -> Unit,
) {
    when (val content = state.content) {
        MemoryCenterContentState.Loading -> item(key = "loading") { LoadingPanel() }
        MemoryCenterContentState.Failed -> item(key = "failed") {
            FailedPanel(onRetry = { MemoryCenterUiIntent.Retry.emit() })
        }

        is MemoryCenterContentState.Loaded -> {
            // 仅当当前分段已有数据时展示检索与快捷筛选栏，空目录保持极简引导。
            val totalForTab = when (state.selectedTab) {
                MemoryCenterTab.Characters -> state.tabCounts.characters
                MemoryCenterTab.SingleChats -> state.tabCounts.singleChats
                MemoryCenterTab.GroupChats -> state.tabCounts.groupChats
            }
            if (totalForTab > 0) {
                item(key = "search_bar_${state.selectedTab.name}") {
                    MemorySearchField(
                        query = state.filter.query,
                        tab = state.selectedTab,
                        onQueryChange = { query ->
                            MemoryCenterUiIntent.ChangeSearchQuery(query).emit()
                        },
                    )
                }
                item(key = "filter_bar_${state.selectedTab.name}") {
                    MemoryFilterBar(
                        tab = state.selectedTab,
                        filter = state.filter,
                        emit = emit,
                    )
                }
            }
            when (state.selectedTab) {
                MemoryCenterTab.Characters -> characterTabItems(
                    characters = content.characters,
                    totalCount = state.tabCounts.characters,
                    hasActiveFilters = state.filter.hasActiveFilters(MemoryCenterTab.Characters),
                    avatars = avatars,
                    emit = emit,
                )

                MemoryCenterTab.SingleChats -> singleChatTabItems(
                    sessions = content.singleChats,
                    groups = content.singleChatGroups,
                    totalCount = state.tabCounts.singleChats,
                    filter = state.filter,
                    avatars = avatars,
                    emit = emit,
                )

                MemoryCenterTab.GroupChats -> groupChatTabItems(
                    sessions = content.groupChats,
                    totalCount = state.tabCounts.groupChats,
                    hasActiveFilters = state.filter.hasActiveFilters(MemoryCenterTab.GroupChats),
                    emit = emit,
                )
            }
        }
    }
}

private fun LazyListScope.characterTabItems(
    characters: List<MemoryCharacterItem>,
    totalCount: Int,
    hasActiveFilters: Boolean,
    avatars: Map<Long, ImageBitmap>,
    emit: MemoryCenterUiIntent.() -> Unit,
) {
    // 首次使用与筛选无匹配项提供不同的恢复入口。
    if (totalCount == 0) {
        item(key = "empty_characters") {
            EmptyTabPanel(
                icon = Icons.Rounded.Person,
                title = stringResource(R.string.no_character_cards),
                subtitle = stringResource(R.string.memory_no_characters),
            )
        }
        return
    }
    if (characters.isEmpty()) {
        item(key = "filter_empty_characters") {
            FilterEmptyPanel(
                showClearAction = hasActiveFilters,
                onClear = { MemoryCenterUiIntent.ClearFilters.emit() },
            )
        }
        return
    }
    items(items = characters, key = { item -> characterItemKey(item.id) }) { item ->
        CharacterMemoryCard(
            item = item,
            image = avatars[item.id],
            onClick = { MemoryCenterUiIntent.OpenCharacter(item.id).emit() },
            onOpenLinkedSessions = {
                MemoryCenterUiIntent.FilterSingleChatsByCharacter(
                    characterId = item.id,
                    characterName = item.name,
                ).emit()
            },
        )
    }
}

private fun LazyListScope.singleChatTabItems(
    sessions: List<MemoryConversationItem>,
    groups: List<MemorySingleChatGroup>,
    totalCount: Int,
    filter: MemoryCenterFilterState,
    avatars: Map<Long, ImageBitmap>,
    emit: MemoryCenterUiIntent.() -> Unit,
) {
    if (totalCount == 0) {
        item(key = "empty_single_chats") {
            EmptyTabPanel(
                icon = Icons.Rounded.ChatBubble,
                title = stringResource(R.string.no_recent_chats),
                subtitle = stringResource(R.string.memory_no_single_chats_desc),
            )
        }
        return
    }
    if (sessions.isEmpty()) {
        item(key = "filter_empty_single_chats") {
            FilterEmptyPanel(
                showClearAction = filter.hasActiveFilters(MemoryCenterTab.SingleChats),
                onClear = { MemoryCenterUiIntent.ClearFilters.emit() },
            )
        }
        return
    }
    // 已锁定单个角色筛选时无需再套一层单角色分组头，直接展示该角色的单聊列表。
    val useGroupedLayout = filter.groupSingleByCharacter && filter.filterCharacterId == null
    if (!useGroupedLayout) {
        items(
            items = sessions,
            key = { session -> conversationItemKey(session.target) },
        ) { session ->
            ConversationMemoryCard(
                item = session,
                avatar = avatars[session.characterId],
                onClick = { MemoryCenterUiIntent.OpenConversation(session.target).emit() },
            )
        }
        return
    }
    groups.forEach { group ->
        val expanded = group.characterId !in filter.collapsedCharacterIds
        item(key = "single_group_${group.characterId}") {
            SingleChatGroupHeader(
                group = group,
                expanded = expanded,
                onClick = { MemoryCenterUiIntent.ToggleCharacterGroup(group.characterId).emit() },
            )
        }
        if (!expanded) return@forEach
        items(
            items = group.sessions,
            key = { session -> conversationItemKey(session.target) },
        ) { session ->
            ConversationMemoryCard(
                item = session,
                avatar = avatars[session.characterId],
                onClick = { MemoryCenterUiIntent.OpenConversation(session.target).emit() },
            )
        }
    }
}

private fun LazyListScope.groupChatTabItems(
    sessions: List<MemoryConversationItem>,
    totalCount: Int,
    hasActiveFilters: Boolean,
    emit: MemoryCenterUiIntent.() -> Unit,
) {
    // 只有筛选导致的空列表才提供清除条件操作。
    if (totalCount == 0) {
        item(key = "empty_group_chats") {
            EmptyTabPanel(
                icon = Icons.Rounded.Groups,
                title = stringResource(R.string.no_group_chats),
                subtitle = stringResource(R.string.memory_no_group_chats_desc),
            )
        }
        return
    }
    if (sessions.isEmpty()) {
        item(key = "filter_empty_group_chats") {
            FilterEmptyPanel(
                showClearAction = hasActiveFilters,
                onClear = { MemoryCenterUiIntent.ClearFilters.emit() },
            )
        }
        return
    }
    items(
        items = sessions,
        key = { session -> conversationItemKey(session.target) },
    ) { session ->
        ConversationMemoryCard(
            item = session,
            avatar = null,
            onClick = { MemoryCenterUiIntent.OpenConversation(session.target).emit() },
        )
    }
}

@Composable
private fun MemorySearchField(
    query: String,
    tab: MemoryCenterTab,
    onQueryChange: (String) -> Unit,
) {
    // 搜索范围随页签变化，提示文字需要和当前可检索字段一致。
    val placeholderRes = when (tab) {
        MemoryCenterTab.Characters -> R.string.search_characters
        MemoryCenterTab.SingleChats -> R.string.memory_search_single_chats
        MemoryCenterTab.GroupChats -> R.string.memory_search_group_chats
    }
    PageOutlinedTextField(
        modifier = Modifier
            .fillMaxWidth()
            .generalContentBackground(RoundedCornerShape(14.dp)),
        value = query,
        onValueChange = onQueryChange,
        leadingIcon = { Icon(imageVector = Icons.Rounded.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.clear_search),
                    )
                }
            }
        },
        placeholder = {
            Text(
                text = stringResource(placeholderRes),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
    )
}

@Composable
private fun MemoryFilterBar(
    tab: MemoryCenterTab,
    filter: MemoryCenterFilterState,
    emit: MemoryCenterUiIntent.() -> Unit,
) {
    // 横向滚动承载筛选胶囊，确保窄屏与多语言译文始终单行整洁不换行挤占高度。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (tab == MemoryCenterTab.SingleChats && filter.filterCharacterId != null) {
            val characterLabel = filter.filterCharacterName.orEmpty()
                .ifBlank { stringResource(R.string.unknown_character) }
            PageFilterChip(
                selected = true,
                onClick = { MemoryCenterUiIntent.ClearCharacterFilter.emit() },
                shape = RoundedCornerShape(10.dp),
                label = {
                    Text(
                        text = stringResource(
                            R.string.memory_filter_character_chip,
                            characterLabel
                        ),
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
            )
        }
        PageFilterChip(
            selected = filter.onlyWithMemories,
            onClick = { MemoryCenterUiIntent.ToggleOnlyWithMemories.emit() },
            shape = RoundedCornerShape(10.dp),
            label = { Text(text = stringResource(R.string.memory_filter_has_memories)) },
        )
        if (tab != MemoryCenterTab.Characters) {
            PageFilterChip(
                selected = filter.onlyRecallEnabled,
                onClick = { MemoryCenterUiIntent.ToggleOnlyRecallEnabled.emit() },
                shape = RoundedCornerShape(10.dp),
                label = { Text(text = stringResource(R.string.memory_filter_recall_on)) },
            )
        }
        if (tab == MemoryCenterTab.SingleChats && filter.filterCharacterId == null) {
            PageFilterChip(
                selected = filter.groupSingleByCharacter,
                onClick = { MemoryCenterUiIntent.ToggleGroupSingleByCharacter.emit() },
                shape = RoundedCornerShape(10.dp),
                label = { Text(text = stringResource(R.string.memory_filter_group_by_character)) },
            )
        }
    }
}

private fun characterItemKey(id: Long): String = "char-$id"

private fun conversationItemKey(target: MemoryTarget): String = "conv-${target.ownerKey}"

@Preview(widthDp = 390, heightDp = 844, showBackground = true, locale = "zh")
@Composable
private fun MemoryCenterCharactersPreview() {
    // 用不同记忆状态的角色检查列表中的数量与操作入口。
    val previewState = MemoryCenterUiState.Normal(
        selectedTab = MemoryCenterTab.Characters,
        tabCounts = MemoryCenterTabCounts(characters = 2, singleChats = 5, groupChats = 1),
        content = MemoryCenterContentState.Loaded(
            characters = listOf(
                MemoryCharacterItem(
                    id = 1L,
                    name = "Lyra",
                    count = 12,
                    sessionCount = 3,
                    sessionMemoryCount = 8,
                    avatarUuid = "",
                ),
                MemoryCharacterItem(
                    id = 2L,
                    name = "Mira",
                    count = 0,
                    sessionCount = 2,
                    sessionMemoryCount = 0,
                    avatarUuid = "",
                ),
            ),
        ),
        settings = MemoryCenterSettingsState(maxItems = 6, maxTokens = 512),
    )
    AppTheme(dynamicColor = false) {
        MemoryCenterLayout(state = previewState, emit = {})
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true, locale = "zh")
@Composable
private fun MemoryCenterSingleChatsPreview() {
    // 用不同角色的单聊对照记忆计数与召回开关状态。
    val previewState = MemoryCenterUiState.Normal(
        selectedTab = MemoryCenterTab.SingleChats,
        tabCounts = MemoryCenterTabCounts(characters = 2, singleChats = 2, groupChats = 1),
        content = MemoryCenterContentState.Loaded(
            characters = emptyList(),
            singleChats = listOf(
                MemoryConversationItem(
                    target = MemoryTarget.Chat(10L),
                    title = "星轨列车夜谈",
                    characterId = 1L,
                    subtitle = "Lyra",
                    memoryCount = 6,
                    inheritMemory = true,
                    recallMemory = true,
                    updatedAt = "12-17 16:40",
                    latestTime = 2L,
                ),
                MemoryConversationItem(
                    target = MemoryTarget.Chat(11L),
                    title = "旧港口探索",
                    characterId = 2L,
                    subtitle = "Mira",
                    memoryCount = 0,
                    inheritMemory = false,
                    recallMemory = false,
                    updatedAt = "12-16 20:15",
                    latestTime = 1L,
                ),
            ),
        ),
        settings = MemoryCenterSettingsState(maxItems = 6, maxTokens = 512),
    )
    AppTheme(dynamicColor = false) {
        MemoryCenterLayout(state = previewState, emit = {})
    }
}
