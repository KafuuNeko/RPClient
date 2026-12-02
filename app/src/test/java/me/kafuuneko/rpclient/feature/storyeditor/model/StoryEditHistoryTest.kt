package me.kafuuneko.rpclient.feature.storyeditor.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class StoryEditHistoryTest {
    @Test
    fun mergesReplacementExpandingBothSidesAndReplaysUndoRedo() {
        val content = "一二三四五六七八"
        val draft = StoryDraft().apply { reset(content) }
        val history = StoryEditHistory()
        val patches = listOf(
            StoryTextPatch(2, "三四", "abc"),
            StoryTextPatch(1, "二abc五", "中"),
            StoryTextPatch(2, "", "😀"),
        )
        patches.forEachIndexed { index, patch ->
            check(draft.apply(patch))
            history.recordManualEdit(patch, emptyList(), 3, eventTimeMillis = 100L + index)
        }

        val entry = checkNotNull(history.nextUndo())
        assertEquals(StoryTextPatch(1, "二三四五", "中😀"), entry.toPatch())
        assertEquals("一中😀六七八", draft.snapshot())
        check(draft.apply(entry.toPatch().reversed()))
        history.confirmUndo(entry)
        assertEquals(content, draft.snapshot())
        assertFalse(history.canUndo)

        val redo = checkNotNull(history.nextRedo())
        check(draft.apply(redo.toPatch()))
        history.confirmRedo(redo)
        assertEquals("一中😀六七八", draft.snapshot())
        assertEquals(3, redo.nextWorldInfoGenerationStep)
    }

    @Test
    fun compositionCanReplaceAfterMergeTimeoutAndCancelToOriginalText() {
        val history = StoryEditHistory()
        history.recordManualEdit(StoryTextPatch(3, "", "ni"), emptyList(), 0, eventTimeMillis = 10L)
        history.recordManualEdit(
            StoryTextPatch(3, "ni", "你"),
            emptyList(),
            0,
            continuingComposition = true,
            eventTimeMillis = 10_000L,
        )
        assertEquals(StoryTextPatch(3, "", "你"), history.nextUndo()?.toPatch())
        history.recordManualEdit(
            StoryTextPatch(3, "你", ""),
            emptyList(),
            0,
            eventTimeMillis = 10_001L
        )
        assertNull(history.nextUndo())
    }

    @Test
    fun separatedEditsAndNewBranchRetainIndependentHistory() {
        val history = StoryEditHistory()
        history.recordManualEdit(StoryTextPatch(3, "", "a"), emptyList(), 0, eventTimeMillis = 10L)
        history.recordManualEdit(StoryTextPatch(7, "", "b"), emptyList(), 0, eventTimeMillis = 15L)
        val separate = checkNotNull(history.nextUndo())
        assertEquals(StoryTextPatch(7, "", "b"), separate.toPatch())
        history.confirmUndo(separate)
        assertEquals(StoryTextPatch(3, "", "a"), history.nextUndo()?.toPatch())
        history.recordManualEdit(
            StoryTextPatch(3, "", "c"),
            emptyList(),
            0,
            eventTimeMillis = 2_000L
        )
        assertFalse(history.canRedo)
    }
}
