package com.ruru.rubato.core.geometry

import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.atan2
import kotlin.math.tan

/** 畫線不能是橫的（F2，2026-12-22）：每一段和水平線的夾角 ≥ 30°，用畫面上的實際形狀算 */
class LineAngleTest {
    /** 起點 0 往下掃，一趟 2 秒：第一趟 y ＝ 0.18 ＋ 0.00032 × t；2,000 是轉折點，之後往上 */
    private val sweep = Sweep(periodMs = 2_000, originMs = 0, yTop = 0.18, yBot = 0.82, firstDir = SweepDirection.DOWN)

    private fun line(t: Long, x: Double, vararg points: Pair<Long, Double>) =
        LineNote(t, x, points.map { LinePoint(it.first, it.second) }, NoteSource.MANUAL)

    private fun LineNote.flat() = firstFlatSegment(sweep)

    @Test
    fun verticalLinesAreAllowed() {
        assertEquals(-1, line(500, 0.5, 700L to 0.5, 900L to 0.5).flat())
    }

    @Test
    fun slantedLinesAreAllowed() {
        // 200 ms ＝ 高度 0.064；x 差 0.05 ＝ 0.089 高度單位，約 36°
        assertEquals(-1, line(500, 0.4, 700L to 0.45, 900L to 0.5).flat())
    }

    @Test
    fun flatLinesAreBlocked() {
        // x 差 0.4 ＝ 0.71 高度單位，高度只差 0.064：約 5°
        assertEquals(0, line(500, 0.2, 700L to 0.6).flat())
    }

    @Test
    fun theSameHeightAcrossTheTurningPointIsFlat() {
        // 1,500 → y 0.66；2,500 → 往回走，同樣是 0.66：高度沒變，不管 x 差多少都是橫的
        assertEquals(0, line(1_500, 0.5, 2_500L to 0.5).flat())
        assertEquals(0, line(1_500, 0.4, 2_500L to 0.6).flat())
    }

    @Test
    fun thirtyDegreeBoundary() {
        // 500 ms ＝ 高度 0.16；剛好 30° 的 x 差 ＝ 0.16 ÷ tan 30° ÷ (16/9)
        val limit = 0.16 / tan(Math.toRadians(30.0)) / Geometry.ASPECT
        assertEquals(0.1559, limit, 0.0001)
        assertEquals(-1, line(0, 0.3, 500L to 0.3 + limit - 0.002).flat())
        assertEquals(-1, line(0, 0.3, 500L to 0.3 + limit).flat())
        assertEquals(0, line(0, 0.3, 500L to 0.3 + limit + 0.002).flat())
        assertEquals(0, line(0, 0.3 + limit + 0.002, 500L to 0.3).flat())
    }

    @Test
    fun boundaryAngleIsTheParameter() {
        val limit = 0.16 / tan(Math.toRadians(30.0)) / Geometry.ASPECT
        val note = line(0, 0.3, 500L to 0.3 + limit + 0.05)
        assertEquals(0, note.firstFlatSegment(sweep, 30.0))
        assertEquals(-1, note.firstFlatSegment(sweep, 20.0))
        val dx = (limit + 0.05) * Geometry.ASPECT
        assertEquals(20.0 < Math.toDegrees(atan2(0.16, dx)), true)
    }

    @Test
    fun reportsTheFirstFlatSegment() {
        // 第 0 段（300 → 400 ms，x 差 0.01）可以，第 1 段（400 → 500 ms，x 差 0.3）太平
        assertEquals(1, line(300, 0.5, 400L to 0.51, 500L to 0.81).flat())
    }

    @Test
    fun aLineCrossingTheTurningPointIsJudgedPerSegment() {
        // 1,800 → 2,000（轉折點，y 0.82）→ 2,200：兩段各自往下、往上，高度都差 0.064
        assertEquals(-1, line(1_800, 0.5, 2_000L to 0.5, 2_200L to 0.5).flat())
        // 第二段（轉折點之後）x 差太大就是橫的
        assertEquals(1, line(1_800, 0.5, 2_000L to 0.5, 2_200L to 0.9).flat())
        // 一條線跨過轉折點，兩端同高：橫的；拆成兩條各自在一趟裡就沒問題
        assertEquals(0, line(1_800, 0.3, 2_200L to 0.7).flat())
        assertEquals(-1, line(1_800, 0.3, 2_000L to 0.34).flat())
        assertEquals(-1, line(2_000, 0.34, 2_200L to 0.38).flat())
    }
}
