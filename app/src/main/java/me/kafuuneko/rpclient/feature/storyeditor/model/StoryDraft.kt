package me.kafuuneko.rpclient.feature.storyeditor.model

/** 草稿中的 UTF-16 半开区间替换。两侧文本也用于校验逆向和重做操作。 */
data class StoryTextPatch(val start: Int, val replacedText: String, val insertedText: String) {
    internal val end: Int
        get() = start + replacedText.length

    internal fun matches(text: CharSequence): Boolean {
        return start >= 0 && start <= text.length && replacedText.length <= text.length - start &&
            replacedText.indices.all { text[start + it] == replacedText[it] }
    }

    internal fun reversed() = StoryTextPatch(start, insertedText, replacedText)

    /** 在前一个补丁插入后的坐标系中合并接触的替换。 */
    internal fun mergeWith(next: StoryTextPatch): StoryTextPatch? {
        val insertedEnd = start + insertedText.length
        if (next.start > insertedEnd || next.end < start) return null

        val leftRemoved = next.replacedText.take((start - next.start).coerceAtLeast(0))
        val rightRemoved = next.replacedText.takeLast((next.end - insertedEnd).coerceAtLeast(0))
        val leftKept = insertedText.take((next.start - start).coerceIn(0, insertedText.length))
        val rightKept = insertedText.drop((next.end - start).coerceIn(0, insertedText.length))
        return StoryTextPatch(
            start = minOf(start, next.start),
            replacedText = leftRemoved + replacedText + rightRemoved,
            insertedText = leftKept + next.insertedText + rightKept,
        ).trimCommonText()
    }

    private fun trimCommonText(): StoryTextPatch {
        val sharedLength = minOf(replacedText.length, insertedText.length)
        var prefix = 0
        while (prefix < sharedLength && replacedText[prefix] == insertedText[prefix]) prefix++
        var suffix = 0
        while (prefix + suffix < sharedLength &&
            replacedText[replacedText.lastIndex - suffix] == insertedText[insertedText.lastIndex - suffix]
        ) suffix++
        return StoryTextPatch(
            start = start + prefix,
            replacedText = replacedText.substring(prefix, replacedText.length - suffix),
            insertedText = insertedText.substring(prefix, insertedText.length - suffix),
        )
    }
}

internal fun StoryUndoEntry.toPatch() = StoryTextPatch(start, replacedText, insertedText)

/** ViewModel 主线程独占的正文草稿；仅在消费者需要时生成不可变全文。 */
internal class StoryDraft {
    private var mBuffer: StringBuilder? = null
    private var mSnapshot: String? = ""

    var version: Long = 0L
        private set

    val length: Int
        get() = mBuffer?.length ?: requireNotNull(mSnapshot).length

    /**
     * 按需生成正文快照，同一版本内复用已有的不可变全文。
     * @return 当前草稿的正文。
     */
    fun snapshot(): String {
        return mSnapshot ?: requireNotNull(mBuffer).toString().also { mSnapshot = it }
    }

    /**
     * 在换章或重载时用新正文建立独立的草稿版本。
     * @param content 新版本的完整正文。
     */
    fun reset(content: String) {
        mBuffer = null
        mSnapshot = content
        version++
    }

    /**
     * 在原文仍匹配时应用局部补丁，正文变化后使全文快照失效。
     * @param patch 基于当前正文坐标的替换。
     * @return 已接受补丁时为 true，原文已变化或范围不匹配时为 false。
     */
    fun apply(patch: StoryTextPatch): Boolean {
        if (!patch.matches(mBuffer ?: requireNotNull(mSnapshot))) return false
        if (patch.replacedText == patch.insertedText) return true
        val buffer = mBuffer ?: StringBuilder(requireNotNull(mSnapshot)).also { mBuffer = it }
        buffer.replace(patch.start, patch.end, patch.insertedText)
        mSnapshot = null
        version++
        return true
    }
}
