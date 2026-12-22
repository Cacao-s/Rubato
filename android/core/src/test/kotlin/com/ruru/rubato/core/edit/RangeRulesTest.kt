package com.ruru.rubato.core.edit

import com.ruru.rubato.core.chart.AnalyzedSpan
import com.ruru.rubato.core.edit.EditFixtures.auto
import com.ruru.rubato.core.edit.EditFixtures.chart
import com.ruru.rubato.core.generator.TimeSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RangeRulesTest {
    private val notes = listOf(auto(5_000, 0.3), auto(15_000, 0.6), auto(25_000, 0.3), auto(35_000, 0.6), auto(55_000, 0.3))
    private val chart = chart(notes).let { it.copy(analyzed = listOf(AnalyzedSpan(0, 40_000, "1.0.0", 1))) }

    private fun plan(start: Long, end: Long, music: Boolean = true) = RangeRules.plan(chart, 0, 30_000, start, end, music)

    @Test
    fun `length limits are 10 seconds to 5 minutes`() {
        assertEquals(RangeProblem.TOO_SHORT, RangeRules.validate(0, 9_999))
        assertNull(RangeRules.validate(0, 10_000))
        assertNull(RangeRules.validate(0, 300_000))
        assertEquals(RangeProblem.TOO_LONG, RangeRules.validate(0, 300_001))
        assertEquals(RangeProblem.BEFORE_START, RangeRules.validate(-1, 20_000))
        assertEquals(RangeProblem.BEYOND_SONG, RangeRules.validate(0, 20_000, songDurationMs = 15_000))
        assertTrue(plan(0, 400_000) is RangePlan.Invalid)
    }

    @Test
    fun `shrinking hides the points outside without deleting`() {
        val p = plan(0, 20_000) as RangePlan.Immediate
        assertEquals(1, p.hidden)
        assertEquals(0, p.returning)
        assertEquals("範圍外的 1 個點會收起來，放寬時會回來", RangeRules.describe(p))
        val state = ChartEditing.withRange(EditFixtures.state(notes), 0, 20_000)
        assertEquals(2, state.playable.size)
        assertEquals(5, state.chart.notes.size)
    }

    @Test
    fun `widening inside analysed spans brings hidden points back`() {
        val p = plan(0, 40_000) as RangePlan.Immediate
        assertEquals(0, p.hidden)
        assertEquals(1, p.returning)
        assertEquals(4, ChartEditing.withRange(EditFixtures.state(notes, end = 20_000), 0, 40_000).playable.size)
    }

    @Test
    fun `widening to a never analysed place needs analysis when music is there`() {
        val p = plan(0, 50_000) as RangePlan.NeedAnalysis
        assertEquals(listOf(TimeSpan(40_000, 50_000)), p.missing)
        assertTrue(RangeRules.describe(p).contains("新增 0:40～0:50，自動產生"))
    }

    @Test
    fun `without music only shrink or widen within the analysed range`() {
        assertTrue(plan(0, 50_000, music = false) is RangePlan.NoMusic)
        assertTrue(plan(0, 35_000, music = false) is RangePlan.Immediate)
        assertTrue(plan(5_000, 20_000, music = false) is RangePlan.Immediate)
        val blocked = plan(0, 50_000, music = false) as RangePlan.NoMusic
        assertEquals(TimeSpan(0, 40_000), blocked.reachable)
        assertTrue(RangeRules.describe(blocked).contains("0:00～0:40"))
    }

    @Test
    fun `same range is unchanged`() {
        assertTrue(plan(0, 30_000) is RangePlan.Unchanged)
    }

    @Test
    fun `adjacent analysed spans merge for the reachable range`() {
        val c = chart.copy(analyzed = listOf(AnalyzedSpan(0, 20_000, "1.0.0", 1), AnalyzedSpan(20_000, 50_000, "1.0.0", 1), AnalyzedSpan(70_000, 80_000, "1.0.0", 1)))
        assertEquals(TimeSpan(0, 50_000), RangeRules.reachableSpan(c, 10_000))
        assertEquals(TimeSpan(70_000, 80_000), RangeRules.reachableSpan(c, 75_000))
        assertNull(RangeRules.reachableSpan(c, 60_000))
    }
}
