package me.kafuuneko.rpclient.feature.memorycenter.presentation

import me.kafuuneko.rpclient.libs.memory.MemoryTarget

/** 记忆管理目录的顶部分段范围，与三种持久化记忆作用域一一对应。 */
enum class MemoryCenterTab {
    Characters,
    SingleChats,
    GroupChats,
}

/** 三个分段的总条目计数，用于固定分段标题展示，不随本地筛选条件跳动。 */
data class MemoryCenterTabCounts(
    val characters: Int = 0,
    val singleChats: Int = 0,
    val groupChats: Int = 0,
)

/** 目录页的本地检索、筛选与单聊分组视图状态。 */
data class MemoryCenterFilterState(
    val query: String = "",
    val onlyWithMemories: Boolean = false,
    val onlyRecallEnabled: Boolean = false,
    val filterCharacterId: Long? = null,
    val filterCharacterName: String? = null,
    val groupSingleByCharacter: Boolean = false,
    val collapsedCharacterIds: Set<Long> = emptySet(),
) {
    /**
     * 判断指定分段下是否存在会收窄展示列表的活跃检索或筛选条件。
     *
     * @param tab 当前展示的分段范围
     * @return 是否处于筛选收窄状态
     */
    fun hasActiveFilters(tab: MemoryCenterTab): Boolean {
        if (query.isNotBlank() || onlyWithMemories) return true
        return when (tab) {
            MemoryCenterTab.Characters -> false
            MemoryCenterTab.SingleChats -> onlyRecallEnabled || filterCharacterId != null
            MemoryCenterTab.GroupChats -> onlyRecallEnabled
        }
    }
}

/** 目录状态包含分段切换、筛选条件、分区列表、普通召回额度及互斥弹窗。 */
sealed class MemoryCenterUiState {
    data object None : MemoryCenterUiState()

    data class Normal(
        val selectedTab: MemoryCenterTab = MemoryCenterTab.Characters,
        val tabCounts: MemoryCenterTabCounts = MemoryCenterTabCounts(),
        val filter: MemoryCenterFilterState = MemoryCenterFilterState(),
        val content: MemoryCenterContentState = MemoryCenterContentState.Loading,
        val settings: MemoryCenterSettingsState = MemoryCenterSettingsState(),
        val dialog: MemoryCenterDialogState = MemoryCenterDialogState.None,
    ) : MemoryCenterUiState()

    data class Finished(val previous: MemoryCenterUiState) : MemoryCenterUiState()
}

/** 记忆目录列表的加载与分区展示状态。 */
sealed interface MemoryCenterContentState {
    data object Loading : MemoryCenterContentState
    data object Failed : MemoryCenterContentState

    data class Loaded(
        val characters: List<MemoryCharacterItem>,
        val singleChats: List<MemoryConversationItem> = emptyList(),
        val singleChatGroups: List<MemorySingleChatGroup> = emptyList(),
        val groupChats: List<MemoryConversationItem> = emptyList(),
    ) : MemoryCenterContentState
}

/** 普通回复的全局记忆召回额度配置。 */
data class MemoryCenterSettingsState(
    val maxItems: Int = 6,
    val maxTokens: Int = 512,
) {
    /** 任一上限为零即代表普通回复记忆召回已关闭。 */
    val recallEnabled: Boolean get() = maxItems > 0 && maxTokens > 0
}

/** 普通回复召回额度的可编辑项。 */
enum class MemoryRecallLimitField {
    MaxItems,
    MaxTokens,
}

/** 目录页互斥弹窗状态。 */
sealed class MemoryCenterDialogState {
    data object None : MemoryCenterDialogState()

    /** 顶栏唤起的普通回复召回额度总览弹窗。 */
    data object RecallLimits : MemoryCenterDialogState()

    /** 单项召回额度的数值输入弹窗。 */
    data class EditLimit(
        val field: MemoryRecallLimitField,
        val draft: String,
    ) : MemoryCenterDialogState()
}

/** 目录中的角色摘要项。 */
data class MemoryCharacterItem(
    val id: Long,
    val name: String,
    val count: Int,
    val sessionCount: Int = 0,
    val sessionMemoryCount: Int = 0,
    val avatarUuid: String,
)

/** 目录中的单聊或群聊记忆摘要项。 */
data class MemoryConversationItem(
    val target: MemoryTarget,
    val title: String,
    val characterId: Long = 0L,
    val subtitle: String = "",
    val memoryCount: Int = 0,
    val inheritMemory: Boolean = true,
    val recallMemory: Boolean = false,
    val updatedAt: String = "",
    val latestTime: Long = 0L,
)

/** 单聊分页按角色折叠展示时的角色分组项。 */
data class MemorySingleChatGroup(
    val characterId: Long,
    val characterName: String,
    val totalMemoryCount: Int,
    val sessions: List<MemoryConversationItem>,
)
