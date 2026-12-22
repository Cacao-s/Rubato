package com.ruru.rubato.core.edit

import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.edit.EditFixtures.auto
import com.ruru.rubato.core.edit.EditFixtures.state
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartEditingTest {
    @Test
    fun `add a tap marks it manual and keeps order`() {
        val result = ChartEditing.add(state(listOf(auto(4_000, 0.5))), ChartEditing.manualTap(2_000, 0.3))
        result as AddResult.Added
        assertEquals(listOf(2_000L, 4_000L), result.state.chart.notes.map { it.t })
        assertEquals(NoteSource.MANUAL, result.note.source)
        assertEquals(1, result.state.manualCount)
    }

    @Test
    fun `x outside the safe area is clamped not rejected`() {
        val note = ChartEditing.manualTap(2_000, 0.01)
        assertEquals(0.054, note.x, 1e-9)
        assertTrue(ChartEditing.add(state(), note) is AddResult.Added)
        assertEquals(0.946, ChartEditing.manualTap(2_000, 1.5).x, 1e-9)
    }

    @Test
    fun `adding on top of an existing point is a duplicate`() {
        val s = state(listOf(auto(2_000, 0.5)))
        val result = ChartEditing.add(s, ChartEditing.manualTap(2_000, 0.5)) as AddResult.Rejected
        assertEquals(AddRejection.DUPLICATE, result.reason)
    }

    @Test
    fun `tap too close to a neighbour is rejected and blockers are reported`() {
        val s = state(listOf(auto(2_000, 0.5)))
        val result = ChartEditing.add(s, ChartEditing.manualTap(2_000, 0.55)) as AddResult.Rejected
        assertEquals(AddRejection.TOO_CLOSE, result.reason)
        assertEquals(s.playable, result.blockers)
    }

    @Test
    fun `a hold bar covering a later tap is rejected`() {
        val s = state(listOf(auto(2_500, 0.5)))
        val hold = ChartEditing.manualHold(2_000, 0.5, 1_000)
        val result = ChartEditing.add(s, hold) as AddResult.Rejected
        assertEquals(AddRejection.COVERS_OTHERS, result.reason)
    }

    @Test
    fun `a tap under an existing hold bar is rejected as covered`() {
        val hold = ChartEditing.manualHold(2_000, 0.5, 1_000)
        val s = (ChartEditing.add(state(), hold) as AddResult.Added).state
        val result = ChartEditing.add(s, ChartEditing.manualTap(2_500, 0.5)) as AddResult.Rejected
        assertEquals(AddRejection.COVERED_BY_LONG, result.reason)
    }

    @Test
    fun `eleventh simultaneous manual point is rejected, ten fit`() {
        var s = state()
        // 5,000 ms 判定線在中間；4,000 ms 在最上面，最左邊的點會被暫停鍵推開、和旁邊的點太近
        val xs = (0 until 10).map { 0.06 + it * 0.08 }
        xs.forEachIndexed { i, x ->
            val r = ChartEditing.add(s, ChartEditing.manualTap(5_000, x))
            assertTrue("point $i", r is AddResult.Added)
            s = (r as AddResult.Added).state
        }
        assertEquals(10, s.manualCount)
        val eleventh = ChartEditing.add(s, ChartEditing.manualTap(5_000, 0.9))
        assertTrue(eleventh is AddResult.Rejected)
        assertEquals(AddRejection.TOO_MANY_SIMULTANEOUS, (eleventh as AddResult.Rejected).reason)
    }

    @Test
    fun `point outside the range is rejected`() {
        val result = ChartEditing.add(state(), ChartEditing.manualTap(31_000, 0.5)) as AddResult.Rejected
        assertEquals(AddRejection.OUT_OF_RANGE, result.reason)
    }

    @Test
    fun `finger limit notice only when the new point crosses it`() {
        var s = state()
        for (x in listOf(0.2, 0.5, 0.8)) s = (ChartEditing.add(s, ChartEditing.manualTap(4_000, x), maxFingers = 3) as AddResult.Added).state
        val fourth = ChartEditing.add(s, ChartEditing.manualTap(4_000, 0.35), maxFingers = 3) as AddResult.Added
        assertTrue(fourth.exceedsFingers)
        val fifth = ChartEditing.add(fourth.state, ChartEditing.manualTap(4_000, 0.65), maxFingers = 3) as AddResult.Added
        assertTrue(!fifth.exceedsFingers)
        val unknown = ChartEditing.add(s, ChartEditing.manualTap(4_000, 0.35)) as AddResult.Added
        assertTrue(!unknown.exceedsFingers)
    }

    @Test
    fun `removing an auto point lowers density base, removing a manual point does not`() {
        val a = auto(2_000, 0.3)
        val s = state(listOf(a, auto(4_000, 0.6)))
        assertEquals(2, s.chart.density.base)
        val removed = ChartEditing.remove(s, s.chart.notes.first())
        assertEquals(1, removed.chart.density.base)
        assertEquals(1, removed.chart.notes.size)

        val withManual = (ChartEditing.add(removed, ChartEditing.manualTap(8_000, 0.5)) as AddResult.Added).state
        val afterManual = ChartEditing.remove(withManual, withManual.chart.notes.first { it.source == NoteSource.MANUAL })
        assertEquals(1, afterManual.chart.density.base)
    }

    @Test
    fun `removing a line removes the whole line`() {
        val line = LineNote(2_000, 0.3, listOf(LinePoint(2_250, 0.32), LinePoint(2_500, 0.34)), NoteSource.MANUAL, null, true)
        val s = (ChartEditing.add(state(), line) as AddResult.Added).state
        val removed = ChartEditing.remove(s, s.chart.notes.single())
        assertTrue(removed.chart.notes.isEmpty())
    }

    @Test
    fun `remove of a point not in the chart changes nothing`() {
        val s = state(listOf(auto(2_000, 0.3)))
        assertSame(s, ChartEditing.remove(s, TapNote(1, 0.5)))
    }

    @Test
    fun `density slider leaves manual points alone and never refills deleted ones`() {
        val autos = (0 until 20).map { auto(2_000L + it * 1_000L, if (it % 2 == 0) 0.3 else 0.7, importance = 1.0 - it * 0.01) }
        var s = state(autos)
        s = (ChartEditing.add(s, ChartEditing.manualTap(3_500, 0.5)) as AddResult.Added).state
        val manual = s.chart.notes.single { it.source == NoteSource.MANUAL }
        val deleted = s.chart.notes.first { it.source == NoteSource.AUTO && it.t == 5_000L }
        s = ChartEditing.remove(s, deleted)
        assertEquals(19, s.chart.density.base)

        val down = ChartEditing.applyDensity(s, 0.5).state
        assertTrue(down.autoCount < 19)
        assertTrue(down.chart.notes.contains(manual))

        val back = ChartEditing.applyDensity(down, 1.0).state
        assertEquals(19, back.autoCount)
        assertTrue(back.chart.notes.none { it.source == NoteSource.AUTO && it.t == 5_000L })
        assertTrue(back.chart.notes.contains(manual))
    }

    @Test
    fun `raising the slider with nothing to add reports maxed out`() {
        val s = state(listOf(auto(2_000, 0.3), auto(4_000, 0.6)))
        val result = ChartEditing.applyDensity(s, 2.0)
        assertTrue(result.maxedOut)
    }

    @Test
    fun `hold hold note keeps its type`() {
        val s = (ChartEditing.add(state(), ChartEditing.manualHold(2_000, 0.5, 500)) as AddResult.Added).state
        assertTrue(s.chart.notes.single() is HoldNote)
        assertEquals(1, s.counts.hold)
    }
}
