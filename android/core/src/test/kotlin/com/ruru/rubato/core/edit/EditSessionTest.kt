package com.ruru.rubato.core.edit

import com.ruru.rubato.core.chart.ChartValidator
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.edit.EditFixtures.auto
import com.ruru.rubato.core.edit.EditFixtures.state
import com.ruru.rubato.core.geometry.yAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditSessionTest {
    private fun added(s: EditState, t: Long, x: Double = 0.5): EditState =
        (ChartEditing.add(s, ChartEditing.manualTap(t, x)) as AddResult.Added).state

    @Test
    fun `fresh session is clean and cannot undo or redo`() {
        val session = EditSession(state(listOf(auto(2_000, 0.5))))
        assertFalse(session.isDirty)
        assertFalse(session.canUndo)
        assertFalse(session.canRedo)
        assertEquals(0, session.difficultyDelta)
    }

    @Test
    fun `commit then undo then redo walks the history`() {
        val session = EditSession(state(listOf(auto(2_000, 0.5))))
        session.commit(added(session.state, 4_000))
        session.commit(added(session.state, 6_000))
        assertEquals(3, session.state.playable.size)
        assertTrue(session.undo())
        assertEquals(2, session.state.playable.size)
        assertTrue(session.undo())
        assertEquals(1, session.state.playable.size)
        assertFalse(session.undo())
        assertTrue(session.redo())
        assertTrue(session.redo())
        assertEquals(3, session.state.playable.size)
        assertFalse(session.redo())
    }

    @Test
    fun `a new commit clears redo`() {
        val session = EditSession(state(listOf(auto(2_000, 0.5))))
        session.commit(added(session.state, 4_000))
        session.undo()
        assertTrue(session.canRedo)
        session.commit(added(session.state, 8_000))
        assertFalse(session.canRedo)
    }

    @Test
    fun `history keeps at most 100 steps`() {
        val session = EditSession(state(listOf(auto(500, 0.5)), end = 1_000_000))
        for (i in 1..120) session.commit(added(session.state, 1_000L + i * 3_000L, 0.3 + (i % 5) * 0.1))
        var undone = 0
        while (session.undo()) undone++
        assertEquals(100, undone)
        assertEquals(21, session.state.playable.size)
    }

    @Test
    fun `dirty follows the saved step, not the number of edits`() {
        val session = EditSession(state(listOf(auto(2_000, 0.5))))
        session.commit(added(session.state, 4_000))
        assertTrue(session.isDirty)
        session.undo()
        assertFalse(session.isDirty)
        session.redo()
        assertTrue(session.isDirty)
        session.markSaved()
        assertFalse(session.isDirty)
        session.undo()
        assertTrue(session.isDirty)
        session.redo()
        assertFalse(session.isDirty)
    }

    @Test
    fun `a draft session starts dirty even before any edit`() {
        val session = EditSession(state(listOf(auto(2_000, 0.5))), startDirty = true)
        assertTrue(session.isDirty)
        session.markSaved()
        assertFalse(session.isDirty)
    }

    @Test
    fun `cannot save without any point, can with one`() {
        val s = state(listOf(auto(2_000, 0.5)))
        val session = EditSession(s)
        assertTrue(session.canSave)
        val note = s.chart.notes.single()
        session.commit(ChartEditing.remove(s, note))
        assertFalse(session.canSave)
        session.undo()
        assertTrue(session.canSave)
    }

    @Test
    fun `hidden points outside the range do not count for saving`() {
        val s = state(listOf(auto(40_000, 0.5)))
        assertFalse(EditSession(s).canSave)
    }

    @Test
    fun `difficulty delta follows the current step`() {
        val autos = (0 until 40).map { auto(1_000L + it * 500L, if (it % 2 == 0) 0.3 else 0.7) }
        val session = EditSession(state(autos))
        val removed = ChartEditing.applyDensity(session.state, 0.5).state
        session.commit(removed)
        assertTrue(session.difficultyDelta < 0)
        session.undo()
        assertEquals(0, session.difficultyDelta)
    }

    @Test
    fun `resumed draft compares difficulty with the saved chart`() {
        val autos = (0 until 40).map { auto(1_000L + it * 500L, if (it % 2 == 0) 0.3 else 0.7) }
        val saved = state(autos)
        val draft = ChartEditing.applyDensity(saved, 0.5).state
        val session = EditSession(draft, startDirty = true, baseDifficulty = saved.difficulty)
        assertEquals(saved.difficulty, session.openedDifficulty)
        assertEquals(draft.difficulty - saved.difficulty, session.difficultyDelta)
        assertTrue(session.difficultyDelta < 0)
    }

    @Test
    fun `the level moves with the song including every step back`() {
        val session = EditSession(state(listOf(auto(2_000, 0.5), auto(9_000, 0.5))))
        session.commit(added(session.state, 4_000))
        session.commit(added(session.state, 6_000))
        session.undo()
        session.shift(700)
        assertEquals(listOf(2_700L, 4_700L, 9_700L), session.state.playable.map { it.t })
        assertEquals(700L, session.state.rangeStartMs)
        assertEquals(EditFixtures.RANGE_END + 700, session.state.rangeEndMs)
        assertTrue(session.isDirty)
        session.redo()
        assertEquals(listOf(2_700L, 4_700L, 6_700L, 9_700L), session.state.playable.map { it.t })
        session.undo()
        session.undo()
        assertFalse(session.isDirty)
        assertEquals(listOf(2_700L, 9_700L), session.state.playable.map { it.t })
        ChartValidator.requireValid(session.state.chart)
    }

    @Test
    fun `what falls before the song is left out`() {
        val line = LineNote(3_000, 0.3, listOf(LinePoint(3_800, 0.5)), source = NoteSource.MANUAL)
        val before = state(listOf(auto(1_000, 0.5), line, HoldNote(5_000, 0.5, 900, source = NoteSource.MANUAL)))
        val moved = before.shifted(-2_500)!!
        assertEquals(0L, moved.rangeStartMs)
        assertEquals(EditFixtures.RANGE_END - 2_500, moved.rangeEndMs)
        assertEquals(listOf(500L, 2_500L), moved.playable.map { it.t })
        assertEquals(listOf(1_300L, 3_400L), moved.playable.map { it.endMs })
        assertEquals(listOf(0L), moved.chart.analyzed.map { it.startMs })
        assertEquals(before.chart.sweep.yAt(3_000L), moved.chart.sweep.yAt(500L), 0.0)
        ChartValidator.requireValid(moved.chart)
        assertEquals(emptyList<String>(), ChartValidator.rangeProblems(moved.chart, 0, moved.rangeEndMs))
    }

    @Test
    fun `a level that would become too short does not move`() {
        assertNull(state(listOf(auto(25_000, 0.5))).shifted(-21_000))
        assertNull("no note left", state(listOf(auto(2_000, 0.5))).shifted(-5_000))
    }
}
