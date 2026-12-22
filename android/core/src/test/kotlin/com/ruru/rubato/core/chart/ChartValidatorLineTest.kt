package com.ruru.rubato.core.chart

import com.ruru.rubato.core.geometry.Geometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 讀進來的畫線也要守「不能是橫的」（F2，2026-12-22） */
class ChartValidatorLineTest {
    private fun chart(vararg notes: Note) = Chart(
        geometryVersion = 1,
        timing = Timing(120.0, false, listOf(0, 500, 1_000, 1_500, 2_000, 2_500, 3_000), listOf(0, 4)),
        sweep = Sweep(2_000, 0, Geometry.Y_TOP, Geometry.Y_BOT, SweepDirection.DOWN),
        density = Density(1.0, 1),
        analyzed = listOf(AnalyzedSpan(0, 10_000, "t", 1)),
        notes = notes.toList(),
    )

    private fun line(t: Long, x: Double, vararg points: Pair<Long, Double>) =
        LineNote(t, x, points.map { LinePoint(it.first, it.second) }, NoteSource.MANUAL)

    @Test
    fun slantedAndVerticalLinesPass() {
        assertEquals(emptyList<String>(), ChartValidator.problems(chart(line(500, 0.4, 700L to 0.45, 900L to 0.5), line(3_000, 0.5, 3_200L to 0.5))))
    }

    @Test
    fun flatLineIsRejected() {
        val problems = ChartValidator.problems(chart(line(500, 0.2, 700L to 0.6)))
        assertEquals(1, problems.size)
        assertTrue(problems.single(), problems.single().startsWith("notes[0]: line segment 0 is flatter than"))
    }

    @Test
    fun requireValidThrowsOnFlatLine() {
        val result = runCatching { ChartValidator.requireValid(chart(line(500, 0.2, 700L to 0.6))) }
        assertTrue(result.exceptionOrNull() is ChartFormatException)
    }
}
