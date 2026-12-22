package com.ruru.rubato.core.edit

import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.edit.EditFixtures.auto
import com.ruru.rubato.core.edit.EditFixtures.chart
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.yAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditGesturesTest {
    private val builder = GestureBuilder(chart())
    private val wholeBeats = GestureBuilder(chart(), SnapDivision.WHOLE)

    @Test
    fun `default snap is half a beat, quarter and off can be chosen`() {
        assertEquals(SnapDivision.HALF, SnapDivision.DEFAULT)
        assertEquals(2_000L, builder.snapTime(2_100))
        builder.snap = SnapDivision.QUARTER
        assertEquals(2_125L, builder.snapTime(2_100))
        builder.snap = SnapDivision.OFF
        assertEquals(2_137L, builder.snapTime(2_137))
    }

    @Test
    fun `snap with fewer than two beats leaves the time alone`() {
        val bare = chart().let { it.copy(timing = it.timing.copy(beats = listOf(0))) }
        assertEquals(1_234L, GestureBuilder(bare).snapTime(1_234))
    }

    @Test
    fun `tap is snapped, manual and clamped`() {
        val tap = builder.tap(2_100, -3.0)
        assertEquals(2_000L, tap.t)
        assertEquals(NoteSource.MANUAL, tap.source)
        assertEquals(Geometry.X_MIN, tap.x, 1e-9)
    }

    @Test
    fun `points next to the pause key are pushed right, not rejected`() {
        // 4,000 ms 判定線在最上面，左上角是暫停鍵（使用者 2026-12-22：暫停鍵不能被節奏點蓋住）
        val y = chart().sweep.yAt(4_000L)
        val tap = builder.tap(4_000, 0.06)
        assertFalse(Geometry.touchesPause(tap.x, y))
        assertTrue(ChartEditing.add(EditFixtures.state(), tap) is AddResult.Added)
        assertEquals(tap.x, builder.holdPaused(4_000, 0.06, null).x, 0.0)
        // 沒經過手勢、直接加的點也推開，和預覽同一個位置
        val added = ChartEditing.add(EditFixtures.state(), ChartEditing.manualTap(4_000, 0.06)) as AddResult.Added
        assertEquals(tap.x, added.note.x, 0.0)
        // 畫線：從下面畫上來，最後一個點到暫停鍵旁邊
        val recorder = LineRecorder(wholeBeats, 3_000, 0.3)
        recorder.update(4_000, 0.06)
        val line = recorder.finish() as LineNote
        assertFalse(Geometry.touchesPause(line.points.last().x, y))
        // 離開最上面就不推
        assertEquals(0.06, builder.tap(5_000, 0.06).x, 0.0)
    }

    @Test
    fun `page maps height to time in both directions`() {
        val sweep = chart().sweep
        val down = PassPage.at(sweep, 500)
        assertEquals(0L, down.startMs)
        assertEquals(2_000L, down.endMs)
        assertEquals(1_000L, down.timeAtY((Geometry.Y_TOP + Geometry.Y_BOT) / 2))
        assertEquals(0L, down.timeAtY(0.0))
        val up = PassPage.at(sweep, 2_500)
        assertEquals(2_000L, up.startMs)
        assertEquals(3_000L, up.timeAtY((Geometry.Y_TOP + Geometry.Y_BOT) / 2))
        assertEquals(2_000L, up.timeAtY(Geometry.Y_BOT))
        assertEquals(4_000L, up.endMs)
    }

    @Test
    fun `paused hold without drag is one beat, with drag follows the snapped end`() {
        assertEquals(500L, builder.holdPaused(2_000, 0.5, null).durationMs)
        assertEquals(1_000L, builder.holdPaused(2_000, 0.5, 2_950).durationMs)
        assertEquals(builder.unitMs(2_000), builder.holdPaused(2_000, 0.5, 2_010).durationMs)
    }

    @Test
    fun `playing hold shorter than half a beat becomes a tap`() {
        assertTrue(builder.holdPlaying(2_000, 2_100, 0.5) is TapNote)
        val hold = builder.holdPlaying(2_000, 3_000, 0.5)
        assertTrue(hold is HoldNote)
        assertEquals(1_000L, (hold as HoldNote).durationMs)
    }

    @Test
    fun `grid between lists each grid line once`() {
        assertEquals(listOf(1_750L, 2_000L, 2_250L, 2_500L, 2_750L, 3_000L), builder.gridBetween(1_600, 3_000))
        assertEquals(listOf(2_500L, 3_000L), wholeBeats.gridBetween(2_000, 3_000))
        assertTrue(builder.gridBetween(3_000, 3_000).isEmpty())
    }

    @Test
    fun `line records a point for every grid line the finger crosses with interpolated x`() {
        val recorder = LineRecorder(wholeBeats, 2_000, 0.2)
        recorder.update(2_250, 0.3)
        assertNull(recorder.preview())
        recorder.update(3_000, 0.8)
        val line = recorder.finish() as LineNote
        assertEquals(2_000L, line.t)
        assertEquals(listOf(2_500L, 3_000L), line.points.map { it.t })
        assertEquals(0.3 + (0.8 - 0.3) * (250.0 / 750.0), line.points[0].x, 1e-9)
        assertEquals(0.8, line.points[1].x, 1e-9)
        assertEquals(NoteSource.MANUAL, line.source)
    }

    @Test
    fun `dragging backwards adds nothing`() {
        val recorder = LineRecorder(wholeBeats, 2_000, 0.2)
        recorder.update(3_000, 0.5)
        val count = (recorder.preview() as LineNote).points.size
        recorder.update(2_400, 0.9)
        recorder.update(2_800, 0.1)
        assertEquals(count, (recorder.preview() as LineNote).points.size)
        recorder.update(3_500, 0.6)
        assertEquals(count + 1, (recorder.preview() as LineNote).points.size)
    }

    @Test
    fun `a line with only its head is a tap`() {
        val recorder = LineRecorder(wholeBeats, 2_000, 0.5)
        recorder.update(2_100, 0.5)
        assertTrue(recorder.finish() is TapNote)
    }

    @Test
    fun `hit test finds a tap head within the radius, ignores other passes`() {
        val page = PassPage.at(chart().sweep, 500)
        val tap = auto(1_000, 0.5)
        val y = page.yAtTime(1_000)
        assertEquals(tap, NoteHitTest.find(listOf(tap), page, 0.5, y, 0.08))
        assertNull(NoteHitTest.find(listOf(tap), page, 0.8, y, 0.08))
        val next = PassPage.at(chart().sweep, 2_500)
        assertNull(NoteHitTest.find(listOf(tap), next, 0.5, next.yAtTime(3_000), 0.08))
    }

    @Test
    fun `hit test on a line anywhere finds the whole line, on a hold bar too`() {
        val page = PassPage.at(chart().sweep, 500)
        val line = ChartEditing.manualLine(0, 0.2, listOf(LinePoint(500, 0.4), LinePoint(1_000, 0.6)))
        val midY = (page.yAtTime(0) + page.yAtTime(500)) / 2
        assertEquals(line, NoteHitTest.find(listOf(line), page, 0.3, midY, 0.05))
        val hold = ChartEditing.manualHold(1_000, 0.7, 500)
        val barMiddleY = page.yAtTime(1_000) + 0.08
        assertNotNull(NoteHitTest.find(listOf(hold), page, 0.7, barMiddleY, 0.05))
        assertNull(NoteHitTest.find(listOf(hold), page, 0.1, page.yAtTime(1_000), 0.05))
    }
}

class GridStepTest {
    private val builder = GestureBuilder(chart())

    @Test
    fun `one step moves to the neighbouring grid line of the current snap unit`() {
        assertEquals(2_250L, builder.nextGrid(2_000))
        assertEquals(2_250L, builder.nextGrid(2_100))
        assertEquals(1_750L, builder.prevGrid(2_000))
        assertEquals(2_000L, builder.prevGrid(2_100))
        builder.snap = SnapDivision.QUARTER
        assertEquals(2_125L, builder.nextGrid(2_000))
    }
}
