package me.kafuuneko.rpclient.feature.memorycenter

import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterContentState
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterDialogState
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterFilterState
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterSettingsState
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterTab
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterTabCounts
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterUiIntent
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCenterUiState
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryCharacterItem
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryConversationItem
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemoryRecallLimitField
import me.kafuuneko.rpclient.feature.memorycenter.presentation.MemorySingleChatGroup
import me.kafuuneko.rpclient.feature.memoryedit.MemoryEditActivity
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.media.CharacterAvatarLoader
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.libs.room.model.MemoryCharacterOverview
import me.kafuuneko.rpclient.libs.room.model.MemoryConversationOverview
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.utils.formatTimestamp
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 角色记忆目录状态持有者。
 * - 统一观察角色与会话的轻量化聚合统计，不查询记忆正文、修订或来源证据。
 * - 将数据库全量快照保存在私有字段中，本地检索、筛选、分组与分页切换均在内存即时重算。
 * - 角色与单聊两个分页共用视口驱动的头像下采样加载器，离屏位图及时释放。
 * - 召回额度通过总览弹窗与数值弹窗两级校验并持久化至全局配置。
 */
class MemoryCenterViewModel :
    CoreViewModelWithEvent<MemoryCenterUiIntent, MemoryCenterUiState>(MemoryCenterUiState.None),
    KoinComponent {
    private val mRepository by inject<MemoryRepository>()
    private val mFiles by inject<FileRepository>()
    private var mSubscription: Job? = null
    private var mCharacters: List<MemoryCharacterOverview> = emptyList()
    private var mConversations: List<MemoryConversationOverview> = emptyList()
    private var mLoaded: Boolean = false
    private val mImages = MutableStateFlow(emptyMap<Long, ImageBitmap>())
    val avatars = mImages.asStateFlow()
    private val mAvatarLoader = lazy {
        CharacterAvatarLoader(mFiles, viewModelScope) { images -> mImages.value = images }
    }

    /** 初始化全局额度配置后启动唯一目录订阅。 */
    @UiIntentObserver(MemoryCenterUiIntent.Init::class)
    private fun onInit() {
        if (!isStateOf<MemoryCenterUiState.None>()) return
        MemoryCenterUiState.Normal(
            settings = MemoryCenterSettingsState(
                maxItems = AppModel.normalMemoryMaxItems,
                maxTokens = AppModel.normalMemoryMaxTokens,
            ),
        ).setup()
        subscribe()
    }

    /** 读取失败可重试，不能把失败展示为空目录。 */
    @UiIntentObserver(MemoryCenterUiIntent.Retry::class)
    private fun onRetry() {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        mLoaded = false
        state.copy(content = MemoryCenterContentState.Loading).setup()
        subscribe()
    }

    /** 订阅角色与会话的聚合计数，刷新时同步更新头像注册表与当前筛选结果。 */
    private fun subscribe() {
        mSubscription?.cancel()
        mSubscription = viewModelScope.launch {
            // 合并角色与会话聚合流，异常时切回可重试错误态。
            mRepository.observeCharacters()
                .combine(mRepository.observeConversations()) { rows, sessions -> rows to sessions }
                .catch { error ->
                    if (error is CancellationException) throw error
                    mLoaded = false
                    getOrNull<MemoryCenterUiState.Normal>()?.copy(
                        content = MemoryCenterContentState.Failed,
                    )?.setup()
                }.collect { (rows, sessions) ->
                    val state = getOrNull<MemoryCenterUiState.Normal>() ?: return@collect
                    // 更新私有快照并刷新共享头像加载器的角色映射。
                    mCharacters = rows
                    mConversations = sessions
                    mLoaded = true
                    mAvatarLoader.value.registerCharacters(rows.associate { row -> row.id to row.avatar })
                    // 复核已锁定的角色筛选，防止角色被删除或改名后展示过期名称。
                    val reconciledFilter = reconcileCharacterFilter(state.filter, rows)
                    publishState(state.copy(filter = reconciledFilter))
                }
        }
    }

    /**
     * 切换顶部分段范围（角色、单聊或群聊）。
     *
     * @param intent 包含目标分段枚举的切换意图
     */
    @UiIntentObserver(MemoryCenterUiIntent.SelectTab::class)
    private fun onSelectTab(intent: MemoryCenterUiIntent.SelectTab) {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        if (state.selectedTab == intent.tab) return
        publishState(state.copy(selectedTab = intent.tab))
    }

    /**
     * 更新检索关键词并即时重算当前列表。
     *
     * @param intent 包含最新搜索词的意图
     */
    @UiIntentObserver(MemoryCenterUiIntent.ChangeSearchQuery::class)
    private fun onChangeSearchQuery(intent: MemoryCenterUiIntent.ChangeSearchQuery) {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        publishState(state.copy(filter = state.filter.copy(query = intent.query)))
    }

    /** 切换是否仅展示存在已保存记忆的角色或会话。 */
    @UiIntentObserver(MemoryCenterUiIntent.ToggleOnlyWithMemories::class)
    private fun onToggleOnlyWithMemories() {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        val updatedFilter = state.filter.copy(onlyWithMemories = !state.filter.onlyWithMemories)
        publishState(state.copy(filter = updatedFilter))
    }

    /** 切换是否仅展示已开启普通回复召回的会话。 */
    @UiIntentObserver(MemoryCenterUiIntent.ToggleOnlyRecallEnabled::class)
    private fun onToggleOnlyRecallEnabled() {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        val updatedFilter = state.filter.copy(onlyRecallEnabled = !state.filter.onlyRecallEnabled)
        publishState(state.copy(filter = updatedFilter))
    }

    /** 切换单聊列表的平铺排序与按角色折叠分组视图。 */
    @UiIntentObserver(MemoryCenterUiIntent.ToggleGroupSingleByCharacter::class)
    private fun onToggleGroupSingleByCharacter() {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        val updatedFilter = state.filter.copy(
            groupSingleByCharacter = !state.filter.groupSingleByCharacter,
        )
        publishState(state.copy(filter = updatedFilter))
    }

    /**
     * 展开或折叠单聊分组视图中的指定角色分组。
     *
     * @param intent 包含目标角色主键的折叠切换意图
     */
    @UiIntentObserver(MemoryCenterUiIntent.ToggleCharacterGroup::class)
    private fun onToggleCharacterGroup(intent: MemoryCenterUiIntent.ToggleCharacterGroup) {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        val collapsed = state.filter.collapsedCharacterIds
        val updated = if (intent.characterId in collapsed) {
            collapsed - intent.characterId
        } else {
            collapsed + intent.characterId
        }
        state.copy(filter = state.filter.copy(collapsedCharacterIds = updated)).setup()
    }

    /**
     * 从角色卡片快捷跳转至单聊分页并锁定筛选该角色名下的全部对话。
     *
     * @param intent 包含目标角色主键与展示名称的联动筛选意图
     */
    @UiIntentObserver(MemoryCenterUiIntent.FilterSingleChatsByCharacter::class)
    private fun onFilterSingleChatsByCharacter(
        intent: MemoryCenterUiIntent.FilterSingleChatsByCharacter,
    ) {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        if (intent.characterId <= 0L) return
        // 清空关键词与记忆/召回窄筛，确保用户直达该角色全部单聊，且有记忆者仍自然排在前列。
        val updatedFilter = state.filter.copy(
            query = "",
            onlyWithMemories = false,
            onlyRecallEnabled = false,
            filterCharacterId = intent.characterId,
            filterCharacterName = intent.characterName,
        )
        publishState(
            state.copy(
                selectedTab = MemoryCenterTab.SingleChats,
                filter = updatedFilter,
            ),
        )
    }

    /** 解除单聊分页中锁定的角色筛选胶囊。 */
    @UiIntentObserver(MemoryCenterUiIntent.ClearCharacterFilter::class)
    private fun onClearCharacterFilter() {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        val updatedFilter = state.filter.copy(
            filterCharacterId = null,
            filterCharacterName = null,
        )
        publishState(state.copy(filter = updatedFilter))
    }

    /** 清空当前分页生效的全部检索与筛选条件。 */
    @UiIntentObserver(MemoryCenterUiIntent.ClearFilters::class)
    private fun onClearFilters() {
        // 只清除当前页签的筛选条件，切换回其他页签仍保留原选择。
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        val updatedFilter = when (state.selectedTab) {
            MemoryCenterTab.Characters -> state.filter.copy(
                query = "",
                onlyWithMemories = false,
            )

            MemoryCenterTab.SingleChats -> state.filter.copy(
                query = "",
                onlyWithMemories = false,
                onlyRecallEnabled = false,
                filterCharacterId = null,
                filterCharacterName = null,
            )

            MemoryCenterTab.GroupChats -> state.filter.copy(
                query = "",
                onlyWithMemories = false,
                onlyRecallEnabled = false,
            )
        }
        publishState(state.copy(filter = updatedFilter))
    }

    /**
     * 导航至角色记忆编辑器，仅传递角色真实 ID，改名或同名卡片不会打开错误目标。
     *
     * @param intent 包含目标角色主键的打开意图
     */
    @UiIntentObserver(MemoryCenterUiIntent.OpenCharacter::class)
    private fun onOpenCharacter(intent: MemoryCenterUiIntent.OpenCharacter) {
        if (intent.id <= 0L) return
        AppViewEvent.StartActivity(
            MemoryEditActivity::class.java,
            MemoryEditActivity.extras(MemoryTarget.Character(intent.id)),
        ).tryEmit()
    }

    /**
     * 打开所选会话的记忆编辑器，保留单聊和群聊的范围区别。
     *
     * @param intent 用户选中的会话范围
     */
    @UiIntentObserver(MemoryCenterUiIntent.OpenConversation::class)
    private fun onOpenConversation(intent: MemoryCenterUiIntent.OpenConversation) {
        AppViewEvent.StartActivity(
            MemoryEditActivity::class.java,
            MemoryEditActivity.extras(intent.target),
        ).tryEmit()
    }

    /**
     * 可见范围变化时记录当前视口角色并取消过时的头像加载。
     *
     * @param intent 包含当前视口可见角色主键集合的意图
     */
    @UiIntentObserver(MemoryCenterUiIntent.VisibleCharactersChanged::class)
    private fun onVisibleCharactersChanged(intent: MemoryCenterUiIntent.VisibleCharactersChanged) {
        mAvatarLoader.value.updateVisibleCharacters(
            characterIds = intent.ids,
            targetSizePx = AVATAR_TARGET_SIZE_PX,
        )
    }

    /** 页面销毁时释放可见缩略图与加载器缓存。 */
    override fun onCleared() {
        if (mAvatarLoader.isInitialized()) mAvatarLoader.value.clear()
        mImages.value = emptyMap()
        super.onCleared()
    }

    /** 从顶栏打开普通回复召回额度总览弹窗。 */
    @UiIntentObserver(MemoryCenterUiIntent.OpenRecallLimits::class)
    private fun onOpenRecallLimits() {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        state.copy(dialog = MemoryCenterDialogState.RecallLimits).setup()
    }

    /**
     * 打开对应额度项的数值编辑弹窗。
     *
     * @param intent 包含待编辑额度字段的点击意图
     */
    @UiIntentObserver(MemoryCenterUiIntent.EditLimitClick::class)
    private fun onEditLimitClick(intent: MemoryCenterUiIntent.EditLimitClick) {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        val currentValue = when (intent.field) {
            MemoryRecallLimitField.MaxItems -> state.settings.maxItems
            MemoryRecallLimitField.MaxTokens -> state.settings.maxTokens
        }
        state.copy(
            dialog = MemoryCenterDialogState.EditLimit(
                field = intent.field,
                draft = currentValue.toString(),
            ),
        ).setup()
    }

    /**
     * 更新额度编辑弹窗中的草稿原文。
     *
     * @param intent 包含最新数值输入草稿的意图
     */
    @UiIntentObserver(MemoryCenterUiIntent.ChangeLimitDraft::class)
    private fun onChangeLimitDraft(intent: MemoryCenterUiIntent.ChangeLimitDraft) {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        val dialog = state.dialog as? MemoryCenterDialogState.EditLimit ?: return
        state.copy(dialog = dialog.copy(draft = intent.value)).setup()
    }

    /** 校验并保存普通回复召回额度，成功后返回总览弹窗以便继续查看或调整另一项。 */
    @UiIntentObserver(MemoryCenterUiIntent.ConfirmLimit::class)
    private fun onConfirmLimit() {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        val dialog = state.dialog as? MemoryCenterDialogState.EditLimit ?: return
        // 解析整数并按字段范围校验。
        val parsed = dialog.draft.trim().toIntOrNull()
        val validRange = when (dialog.field) {
            MemoryRecallLimitField.MaxItems -> 0..MAX_RECALL_ITEMS
            MemoryRecallLimitField.MaxTokens -> 0..MAX_RECALL_TOKENS
        }
        if (parsed == null || parsed !in validRange) {
            AppViewEvent.PopupToastMessageByResId(R.string.memory_limits_invalid).tryEmit()
            return
        }
        // 持久化合法额度并回到召回额度总览弹窗。
        val updatedSettings = when (dialog.field) {
            MemoryRecallLimitField.MaxItems -> {
                AppModel.normalMemoryMaxItems = parsed
                state.settings.copy(maxItems = parsed)
            }

            MemoryRecallLimitField.MaxTokens -> {
                AppModel.normalMemoryMaxTokens = parsed
                state.settings.copy(maxTokens = parsed)
            }
        }
        state.copy(
            settings = updatedSettings,
            dialog = MemoryCenterDialogState.RecallLimits,
        ).setup()
    }

    /** 单项编辑弹窗取消时退回召回额度总览弹窗，总览弹窗关闭时回到目录主体。 */
    @UiIntentObserver(MemoryCenterUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        val nextDialog = when (state.dialog) {
            is MemoryCenterDialogState.EditLimit -> MemoryCenterDialogState.RecallLimits
            MemoryCenterDialogState.RecallLimits,
            MemoryCenterDialogState.None -> MemoryCenterDialogState.None
        }
        state.copy(dialog = nextDialog).setup()
    }

    /** 优先关闭当前弹窗，否则保留最后一帧供宿主结束动画使用。 */
    @UiIntentObserver(MemoryCenterUiIntent.Back::class)
    private fun onBack() {
        val state = getOrNull<MemoryCenterUiState.Normal>() ?: return
        if (state.dialog != MemoryCenterDialogState.None) {
            onDismissDialog()
            return
        }
        MemoryCenterUiState.Finished(state).setup()
    }

    /** 依据内存快照和最新筛选条件重算三个分段的展示数据并发布状态。 */
    private fun publishState(state: MemoryCenterUiState.Normal) {
        if (!mLoaded) {
            state.setup()
            return
        }
        // 先统计各分段总量，避免筛选导致顶部分段标题计数跳动。
        val allSingle = mConversations.filterNot { conversation -> conversation.isGroup }
        val allGroup = mConversations.filter { conversation -> conversation.isGroup }
        val counts = MemoryCenterTabCounts(
            characters = mCharacters.size,
            singleChats = allSingle.size,
            groupChats = allGroup.size,
        )
        // 按当前检索与筛选条件生成角色、单聊和群聊视图列表。
        val filter = state.filter
        val query = filter.query.trim()
        val characters = buildFilteredCharacters(query = query, filter = filter)
        val singleChats = buildFilteredSingleChats(
            source = allSingle,
            query = query,
            filter = filter,
        )
        val singleChatGroups = buildSingleChatGroups(singleChats)
        val groupChats = buildFilteredGroupChats(
            source = allGroup,
            query = query,
            filter = filter,
        )
        state.copy(
            tabCounts = counts,
            content = MemoryCenterContentState.Loaded(
                characters = characters,
                singleChats = singleChats,
                singleChatGroups = singleChatGroups,
                groupChats = groupChats,
            ),
        ).setup()
    }

    /** 过滤角色目录快照，保留有通用记忆或关联会话记忆的角色优先顺序。 */
    private fun buildFilteredCharacters(
        query: String,
        filter: MemoryCenterFilterState,
    ): List<MemoryCharacterItem> {
        // 先按查询条件收窄角色范围，避免为不可见记录构造卡片。
        return mCharacters.asSequence()
            .filter { row ->
                val matchesQuery = query.isEmpty() || row.name.contains(query, ignoreCase = true)
                val matchesMemory = !filter.onlyWithMemories ||
                    row.memoryCount > 0 ||
                    row.sessionMemoryCount > 0
                matchesQuery && matchesMemory
            }
            .map { row ->
                MemoryCharacterItem(
                    id = row.id,
                    name = row.name,
                    count = row.memoryCount,
                    sessionCount = row.sessionCount,
                    sessionMemoryCount = row.sessionMemoryCount,
                    avatarUuid = row.avatar,
                )
            }
            .toList()
    }

    /** 过滤并按“有记忆 > 已开召回 > 记忆数 > 最近活跃”优先排序单聊列表。 */
    private fun buildFilteredSingleChats(
        source: List<MemoryConversationOverview>,
        query: String,
        filter: MemoryCenterFilterState,
    ): List<MemoryConversationItem> {
        // 单聊的角色范围与记忆筛选同时生效，分组只包含命中项。
        return source.asSequence()
            .filter { row ->
                val matchesCharacter = filter.filterCharacterId == null ||
                    row.characterId == filter.filterCharacterId
                val matchesQuery = query.isEmpty() ||
                    row.title.contains(query, ignoreCase = true) ||
                    row.subtitle.contains(query, ignoreCase = true)
                val matchesMemory = !filter.onlyWithMemories || row.memoryCount > 0
                val matchesRecall = !filter.onlyRecallEnabled || row.recallMemory
                matchesCharacter && matchesQuery && matchesMemory && matchesRecall
            }
            .sortedWith(CONVERSATION_PRIORITY_COMPARATOR)
            .map { row -> row.toUiItem() }
            .toList()
    }

    /** 将已过滤排序的单聊按所属角色聚合成可折叠分组，有记忆的角色分组自动置顶。 */
    private fun buildSingleChatGroups(
        sessions: List<MemoryConversationItem>,
    ): List<MemorySingleChatGroup> {
        // 先聚合筛选后的会话，分组计数必须与展开后的列表一致。
        return sessions.groupBy { session -> session.characterId }
            .map { (characterId, groupSessions) ->
                MemorySingleChatGroup(
                    characterId = characterId,
                    characterName = groupSessions.firstOrNull()?.subtitle.orEmpty(),
                    totalMemoryCount = groupSessions.sumOf { session -> session.memoryCount },
                    sessions = groupSessions,
                )
            }
            .sortedWith(
                compareByDescending<MemorySingleChatGroup> { group -> group.totalMemoryCount > 0 }
                    .thenByDescending { group -> group.totalMemoryCount }
                    .thenByDescending { group ->
                        group.sessions.maxOfOrNull { session -> session.latestTime } ?: 0L
                    }
                    .thenBy { group -> group.characterName.lowercase() },
            )
    }

    /** 过滤并按记忆与召回优先级排序群聊列表。 */
    private fun buildFilteredGroupChats(
        source: List<MemoryConversationOverview>,
        query: String,
        filter: MemoryCenterFilterState,
    ): List<MemoryConversationItem> {
        // 群聊独立判断记忆与召回状态，不套用单聊的角色条件。
        return source.asSequence()
            .filter { row ->
                val matchesQuery = query.isEmpty() ||
                    row.title.contains(query, ignoreCase = true) ||
                    row.subtitle.contains(query, ignoreCase = true)
                val matchesMemory = !filter.onlyWithMemories || row.memoryCount > 0
                val matchesRecall = !filter.onlyRecallEnabled || row.recallMemory
                matchesQuery && matchesMemory && matchesRecall
            }
            .sortedWith(CONVERSATION_PRIORITY_COMPARATOR)
            .map { row -> row.toUiItem() }
            .toList()
    }

    /** 将角色筛选锁定与最新数据库角色列表对齐，角色删除时自动解除锁定。 */
    private fun reconcileCharacterFilter(
        filter: MemoryCenterFilterState,
        rows: List<MemoryCharacterOverview>,
    ): MemoryCenterFilterState {
        val targetId = filter.filterCharacterId ?: return filter
        val matched = rows.firstOrNull { row -> row.id == targetId }
        return if (matched == null) {
            filter.copy(filterCharacterId = null, filterCharacterName = null)
        } else if (matched.name != filter.filterCharacterName) {
            filter.copy(filterCharacterName = matched.name)
        } else {
            filter
        }
    }

    private fun MemoryConversationOverview.toUiItem(): MemoryConversationItem {
        val target = if (isGroup) MemoryTarget.Group(id) else MemoryTarget.Chat(id)
        val formattedTime = if (latest > 0L) latest.formatTimestamp("MM-dd HH:mm") else ""
        return MemoryConversationItem(
            target = target,
            title = title,
            characterId = characterId,
            subtitle = subtitle,
            memoryCount = memoryCount,
            inheritMemory = inheritMemory,
            recallMemory = recallMemory,
            updatedAt = formattedTime,
            latestTime = latest,
        )
    }

    companion object {
        private const val MAX_RECALL_ITEMS = 100
        private const val MAX_RECALL_TOKENS = 32768
        private const val AVATAR_TARGET_SIZE_PX = 144

        private val CONVERSATION_PRIORITY_COMPARATOR =
            compareByDescending<MemoryConversationOverview> { row -> row.memoryCount > 0 }
                .thenByDescending { row -> row.recallMemory }
                .thenByDescending { row -> row.memoryCount }
                .thenByDescending { row -> row.latest }
                .thenByDescending { row -> row.id }
    }
}
