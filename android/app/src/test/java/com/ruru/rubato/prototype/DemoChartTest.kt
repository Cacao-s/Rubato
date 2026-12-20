package com.ruru.rubato.prototype

import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.ChartValidator
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.SweepDirection
import com.ruru.rubato.core.geometry.directionAt
import com.ruru.rubato.core.geometry.headY
import com.ruru.rubato.core.geometry.passIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoChartTest {
    private val chart = DemoChart.build()

    @Test
    fun isAValidChartWithAllThreeKinds() {
        assertEquals(emptyList<String>(), ChartValidator.problems(chart))
        assertEquals(emptyList<String>(), ChartValidator.rangeProblems(chart, DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS))
        val counts = ChartStats.counts(chart.notes)
        assertTrue(counts.tap > 0 && counts.hold > 0 && counts.line > 0)
        assertTrue(ChartStats.maxSimultaneous(chart.notes) <= ChartStats.MAX_SIMULTANEOUS_AUTO)
    }

    @Test
    fun linesNeverCrossATurningPoint() {
        for (line in chart.notes.filterIsInstance<LineNote>()) {
            assertEquals(chart.sweep.passIndex(line.t.toDouble()), chart.sweep.passIndex(line.endMs.toDouble()))
        }
    }

    @Test
    fun hasAHoldWhoseBarRunsPastTheEdge() {
        val sweep = chart.sweep
        val speed = (sweep.yBot - sweep.yTop) / sweep.periodMs
        assertTrue(
            chart.notes.filterIsInstance<HoldNote>().any {
                val sign = if (sweep.directionAt(it.t.toDouble()) == SweepDirection.DOWN) 1 else -1
                val end = it.headY(sweep) + sign * it.durationMs * speed
                end > 1.0 || end < 0.0
            },
        )
    }

    @Test
    fun hasTwoLinesChainedAtATurningPoint() {
        val lines = chart.notes.filterIsInstance<LineNote>()
        assertTrue(lines.zipWithNext().any { (a, b) -> b.t - a.endMs in 1..500 && a.points.last().x == b.x })
    }
}
