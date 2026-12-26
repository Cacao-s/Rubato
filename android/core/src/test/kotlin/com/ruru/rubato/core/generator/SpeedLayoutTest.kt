package com.ruru.rubato.core.generator

import com.ruru.rubato.core.analysis.pitch.PitchNote
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.legs
import com.ruru.rubato.core.geometry.passStartMs
import com.ruru.rubato.core.geometry.yAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SpeedLayoutTest {
    private val sweep = Sweep(2_000, 0, Geometry.Y_TOP, Geometry.Y_BOT, SweepDirection.DOWN)

    private fun busy(): Chart {
        val random = Random(7)
        var midi = 64
        val melody: List<PitchNote> = (START until END step 375).map { t ->
            midi = (midi + random.nextInt(-4, 5)).coerceIn(55, 74)
            Fixtures.note(t, if (t % 1_500 == 500L) 1_100 else 300, midi)
        }
        val input = AnalysisInput(
            onsets = Fixtures.onsetsFor(melody) + Fixtures.drums(0, SONG_END),
            beats = Fixtures.grid(bpm = 160.0, untilMs = SONG_END),
            pitchNotes = melody,
            voiceSegments = listOf(Fixtures.vocal(0, SONG_END)),
        )
        return ChartGenerator.generate(input, START, END).chart
    }

    private fun clashes(chart: Chart): Int {
        val rules = NotePlacement(chart.sweep)
        val shapes = chart.notes.map(rules::shapeOf)
        return shapes.indices.sumOf { i -> (0 until i).count { rules.conflict(shapes[i], shapes[it]) != null } }
    }

    @Test
    fun theOwnSpeedOfTheLevelChangesNothing() {
        val chart = busy()
        assertEquals(chart, SpeedLayout.apply(chart, PlaySpeed.NORMAL, START, END))
    }

    @Test
    fun fasterLinesKeepTheRhythmAndLeaveEveryNoteInSight() {
        val chart = busy()
        val notes = chart.playableNotes(START, END).sortedWith(NOTE_ORDER)
        for (speed in listOf(PlaySpeed.FAST, PlaySpeed.DOUBLE)) {
            val played = SpeedLayout.apply(chart, speed, START, END)
            assertEquals(speed, played.sweep.speed)
            assertEquals(notes.map { Triple(it.t, it::class, it.endMs) }, played.notes.map { Triple(it.t, it::class, it.endMs) })
            assertTrue(played.notes.all(NotePlacement(played.sweep)::inBounds))
            assertTrue("faster lines do cover notes", clashes(chart.copy(sweep = played.sweep, notes = notes)) > 0)
            assertEquals(0, clashes(played))
            val moved = notes.zip(played.notes).count { (before, after) -> before.x != after.x }
            assertTrue("$moved of ${notes.size}", moved < 0.3 * notes.size)
            assertEquals("the same every time", played, SpeedLayout.apply(chart, speed, START, END))
        }
    }

    @Test
    fun aLineFollowsTheJudgementLineAroundItsTurn() {
        val line = LineNote(1_000, 0.3, listOf(LinePoint(1_900, 0.6)))
        assertEquals(listOf(2), line.legs(sweep).map { it.size })
        val leg = line.legs(sweep.copy(speed = PlaySpeed.FAST)).single()
        assertEquals(3, leg.size)
        assertEquals(Geometry.Y_BOT, leg[1].y, 0.0)
        val turn = 1_000.0 * 4 / 3
        assertEquals(0.3 + 0.3 * (turn - 1_000) / 900, leg[1].x, 1e-9)
        assertTrue(leg[2].y < Geometry.Y_BOT)
    }

    @Test
    fun oneAndAHalfTimesStaysOnTheBeatForever() {
        val fast = sweep.copy(speed = PlaySpeed.FAST)
        assertEquals(sweep.passStartMs(200), fast.passStartMs(300))
        assertEquals(sweep.yAt(400_000L), fast.yAt(400_000L), 1e-9)
    }

    private companion object {
        const val START = 2_000L
        const val END = 62_000L
        const val SONG_END = 65_000L
    }
}
