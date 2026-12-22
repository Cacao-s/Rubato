package com.ruru.rubato.core.edit

import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import com.ruru.rubato.core.geometry.Geometry
import org.junit.Assert.assertEquals
import org.junit.Test

class PassPageTest {
    /** 第 0 趟 100～1600，第 1 趟 1600～3100，第 -1 趟 -1400～100 */
    private val sweep = Sweep(1_500, 100, Geometry.Y_TOP, Geometry.Y_BOT, SweepDirection.DOWN)

    @Test
    fun `a pass that only touches the range start is skipped`() {
        assertEquals(0L, PassPage.visibleRange(sweep, 0, 10_000).first)
    }

    @Test
    fun `a pass with too little overlap at the start is skipped`() {
        assertEquals(1L, PassPage.visibleRange(sweep, 1_450, 10_000).first)
        assertEquals(0L, PassPage.visibleRange(sweep, 1_300, 10_000).first)
    }

    @Test
    fun `a pass that only touches the range end is skipped`() {
        assertEquals(1L, PassPage.visibleRange(sweep, 0, 3_110).last)
        assertEquals(2L, PassPage.visibleRange(sweep, 0, 3_400).last)
    }

    @Test
    fun `a range shorter than one pass keeps one pass`() {
        val range = PassPage.visibleRange(sweep, 200, 260)
        assertEquals(0L, range.first)
        assertEquals(0L, range.last)
    }

    @Test
    fun `the first pass label starts at the range start`() {
        val first = PassPage(sweep, PassPage.visibleRange(sweep, 1_300, 10_000).first)
        assertEquals(1_300L to 1_600L, first.labelSpan(1_300, 10_000))
    }

    @Test
    fun `the last pass label ends at the range end`() {
        val last = PassPage(sweep, PassPage.visibleRange(sweep, 0, 3_400).last)
        assertEquals(3_100L to 3_400L, last.labelSpan(0, 3_400))
    }

    @Test
    fun `a pass inside the range keeps its own times`() {
        assertEquals(1_600L to 3_100L, PassPage(sweep, 1).labelSpan(0, 10_000))
    }

    @Test
    fun `a range shorter than one pass labels just the range`() {
        assertEquals(200L to 260L, PassPage(sweep, 0).labelSpan(200, 260))
    }
}
