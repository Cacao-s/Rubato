package com.ruru.rubato.core.edit

import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class PassPageTest {
    /** 第 0 趟 100～1600，第 1 趟 1600～3100，第 -1 趟 -1400～100 */
    private val sweep = Sweep(1_500, 100, 0.18, 0.82, SweepDirection.DOWN)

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
}
