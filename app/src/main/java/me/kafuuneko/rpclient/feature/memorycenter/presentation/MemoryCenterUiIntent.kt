package me.kafuuneko.rpclient.feature.memorycenter.presentation

import me.kafuuneko.rpclient.libs.memory.MemoryTarget

/** 目录页的分段切换、检索筛选、额度配置与可见头像请求统一交给 ViewModel。 */
sealed class MemoryCenterUiIntent {
    data object Init : MemoryCenterUiIntent()
    data object Back : MemoryCenterUiIntent()
    data object Retry : MemoryCenterUiIntent()
    data class SelectTab(val tab: MemoryCenterTab) : MemoryCenterUiIntent()
    data class ChangeSearchQuery(val query: String) : MemoryCenterUiIntent()
    data object ToggleOnlyWithMemories : MemoryCenterUiIntent()
    data object ToggleOnlyRecallEnabled : MemoryCenterUiIntent()
    data object ToggleGroupSingleByCharacter : MemoryCenterUiIntent()
    data class ToggleCharacterGroup(val characterId: Long) : MemoryCenterUiIntent()
    data class FilterSingleChatsByCharacter(
        val characterId: Long,
        val characterName: String,
    ) : MemoryCenterUiIntent()

    data object ClearCharacterFilter : MemoryCenterUiIntent()
    data object ClearFilters : MemoryCenterUiIntent()
    data class OpenConversation(val target: MemoryTarget) : MemoryCenterUiIntent()
    data class OpenCharacter(val id: Long) : MemoryCenterUiIntent()
    data class VisibleCharactersChanged(val ids: Set<Long>) : MemoryCenterUiIntent()
    data object OpenRecallLimits : MemoryCenterUiIntent()
    data class EditLimitClick(val field: MemoryRecallLimitField) : MemoryCenterUiIntent()
    data class ChangeLimitDraft(val value: String) : MemoryCenterUiIntent()
    data object ConfirmLimit : MemoryCenterUiIntent()
    data object DismissDialog : MemoryCenterUiIntent()
}
