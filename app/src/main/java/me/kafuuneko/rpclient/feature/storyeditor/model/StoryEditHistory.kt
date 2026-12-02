package me.kafuuneko.rpclient.feature.storyeditor.model

import me.kafuuneko.rpclient.libs.room.repository.StoryLorebookRuntimeState

/**
 * 保存当前编辑器会话中的正文修改历史。
 *
 * AI 结果与用户输入进入同一个 undo/redo 栈。相邻且时间接近的用户输入会合并为一次
 * 修改，使标记和撤销以输入片段为单位，而不是每个字符一条记录。
 * 容量限制避免长时间编辑时无限保留生成文本副本。
 */
internal class StoryEditHistory(
    private val mMaxEntries: Int = DEFAULT_MAX_ENTRIES
) {
    private val mUndoEntries = ArrayDeque<StoryUndoEntry>()
    private val mRedoEntries = ArrayDeque<StoryUndoEntry>()
    private var mLastManualEditAtMillis: Long? = null

    val canUndo: Boolean
        get() = mUndoEntries.isNotEmpty()

    val canRedo: Boolean
        get() = mRedoEntries.isNotEmpty()

    init {
        require(mMaxEntries > 0) { "Story edit history capacity must be positive" }
    }

    fun record(entry: StoryUndoEntry) {
        addUndoEntry(entry)
        mRedoEntries.clear()
        mLastManualEditAtMillis = null
    }

    fun nextUndo(): StoryUndoEntry? = mUndoEntries.lastOrNull()

    fun nextRedo(): StoryUndoEntry? = mRedoEntries.lastOrNull()

    fun confirmUndo(entry: StoryUndoEntry) {
        check(mUndoEntries.lastOrNull() == entry) { "Undo history changed before commit" }
        mUndoEntries.removeLast()
        mRedoEntries.addLast(entry)
        mLastManualEditAtMillis = null
    }

    fun confirmRedo(entry: StoryUndoEntry) {
        check(mRedoEntries.lastOrNull() == entry) { "Redo history changed before commit" }
        mRedoEntries.removeLast()
        mUndoEntries.addLast(entry)
        mLastManualEditAtMillis = null
    }

    /**
     * 世界书选择变化后将历史快照对齐到当前条目集合。
     *
     * 正文撤销不应反向修改用户的世界书选择：已取消的条目从旧快照移除，
     * 新增条目使用当前运行态补齐，已保留条目仍保留各次生成前后的时序状态。
     */
    fun rebaseWorldInfoStates(currentStates: List<StoryLorebookRuntimeState>) {
        fun rebase(states: List<StoryLorebookRuntimeState>): List<StoryLorebookRuntimeState> {
            val stateById = states.associateBy { it.lorebookEntryId }
            return currentStates.map { current ->
                stateById[current.lorebookEntryId] ?: current
            }
        }

        fun StoryUndoEntry.rebased(): StoryUndoEntry = copy(
            previousWorldInfoStates = rebase(previousWorldInfoStates),
            nextWorldInfoStates = rebase(nextWorldInfoStates),
        )

        val rebasedUndo = mUndoEntries.map { it.rebased() }
        val rebasedRedo = mRedoEntries.map { it.rebased() }
        mUndoEntries.clear()
        mUndoEntries.addAll(rebasedUndo)
        mRedoEntries.clear()
        mRedoEntries.addAll(rebasedRedo)
        mLastManualEditAtMillis = null
    }

    /**
     * 记录精确替换区间。相邻输入和同一输入法组合中的重叠修改可以共用一个撤销项。
     *
     * @param patch 本次正文替换。
     * @param worldInfoStates 编辑前后的世界书运行态。
     * @param worldInfoGenerationStep 编辑前后的世界书生成轮次。
     * @param continuingComposition 是否仍在修改同一次输入法组合文本。
     * @param eventTimeMillis 用来判定连续输入的时间。
     */
    fun recordManualEdit(
        patch: StoryTextPatch,
        worldInfoStates: List<StoryLorebookRuntimeState>,
        worldInfoGenerationStep: Int,
        continuingComposition: Boolean = false,
        eventTimeMillis: Long = System.currentTimeMillis(),
    ) {
        if (patch.replacedText == patch.insertedText) return
        val latest = mUndoEntries.lastOrNull()
        val elapsed = mLastManualEditAtMillis?.let { eventTimeMillis - it }
        // 只在两次替换接触时合并，避免把跨段编辑间隔内的正文复制到历史中。
        val merged = latest?.takeIf {
            it.source == StoryEditSource.User &&
                (continuingComposition || elapsed != null && elapsed in 0..MANUAL_EDIT_MERGE_MILLIS)
        }?.toPatch()?.mergeWith(patch)
        if (merged != null) mUndoEntries.removeLast()
        mRedoEntries.clear()

        val change = merged ?: patch
        if (change.replacedText == change.insertedText) {
            mLastManualEditAtMillis = null
            return
        }
        // 手工替换不移动世界书时钟；与 AI 编辑仍共用同一历史顺序。
        val worldInfo = worldInfoStates.toList()
        addUndoEntry(
            StoryUndoEntry(
                start = change.start,
                insertedText = change.insertedText,
                replacedText = change.replacedText,
                previousWorldInfoStates = worldInfo,
                previousWorldInfoGenerationStep = worldInfoGenerationStep,
                nextWorldInfoStates = worldInfo,
                nextWorldInfoGenerationStep = worldInfoGenerationStep,
                source = StoryEditSource.User,
            ),
        )
        mLastManualEditAtMillis = eventTimeMillis
    }

    fun clear() {
        mUndoEntries.clear()
        mRedoEntries.clear()
        mLastManualEditAtMillis = null
    }

    private fun addUndoEntry(entry: StoryUndoEntry) {
        if (mUndoEntries.size == mMaxEntries) mUndoEntries.removeFirst()
        mUndoEntries.addLast(entry)
    }

    companion object {
        /** 撤销栈最大容量。 */
        const val DEFAULT_MAX_ENTRIES = 50

        /** 用户连续手写输入合并为同一撤销项的最大时间窗口（毫秒）。 */
        const val MANUAL_EDIT_MERGE_MILLIS = 1_500L
    }
}
