package me.kafuuneko.rpclient.feature.storyeditor.presentation

import me.kafuuneko.rpclient.feature.storyeditor.model.StoryTextPatch

/** 原生正文视图在主线程同步发送的输入意图。 */
internal sealed interface StoryEditorInputIntent {
    /** 在当前版本的正文中替换一个文本区间。 */
    data class EditDraft(
        val chapterId: Long,
        val version: Long,
        val patch: StoryTextPatch,
        val isComposing: Boolean,
    ) : StoryEditorInputIntent

    /** 开始或结束输入法的文本组合。 */
    data class ChangeComposition(
        val chapterId: Long,
        val version: Long,
        val isComposing: Boolean,
    ) : StoryEditorInputIntent
}
