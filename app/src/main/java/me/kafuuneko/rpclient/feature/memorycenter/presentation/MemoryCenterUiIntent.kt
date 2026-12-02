package me.kafuuneko.rpclient.feature.memorycenter.presentation

import me.kafuuneko.rpclient.libs.memory.MemoryTarget

/** 目录点击、额度编辑及可见缩略图请求统一交给 ViewModel。 */
sealed class MemoryCenterUiIntent {
    data object Init : MemoryCenterUiIntent()
    data object Back : MemoryCenterUiIntent()
    data object Retry : MemoryCenterUiIntent()
    data class OpenConversation(val target: MemoryTarget) : MemoryCenterUiIntent()
    data class OpenCharacter(val id: Long) : MemoryCenterUiIntent()
    data class VisibleCharactersChanged(val ids: Set<Long>) : MemoryCenterUiIntent()
    data class EditLimitClick(val field: MemoryRecallLimitField) : MemoryCenterUiIntent()
    data class ChangeLimitDraft(val value: String) : MemoryCenterUiIntent()
    data object ConfirmLimit : MemoryCenterUiIntent()
    data object DismissDialog : MemoryCenterUiIntent()
}
