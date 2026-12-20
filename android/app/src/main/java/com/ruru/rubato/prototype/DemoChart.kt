package com.ruru.rubato.prototype

import com.ruru.rubato.core.chart.AnalyzedSpan
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.Density
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.chart.Timing
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.JudgeLine

/**
 * 測試譜面（只給試玩原型用）：用固定的譜面確認三種節奏點、同時的點、
 * 超出邊緣的長條、轉折點分成兩條的畫線都畫得出來、按得到。沒有音樂，時鐘用系統時鐘（WD-05）。
 *
 * 120 BPM，判定線一趟 4 拍 ＝ 2 秒，起點 0、第一趟往下；範圍 0～34 秒。
 */
object DemoChart {
    const val TITLE = "測試譜面"
    const val RANGE_START_MS = 0L
    const val RANGE_END_MS = 34_000L
    private const val BPM = 120.0

    fun build(): Chart {
        val notes = ArrayList<Note>()
        fun tap(t: Long, x: Double) {
            notes += TapNote(t, x, importance = 0.5)
        }

        // 2～8 秒：每拍一個點擊，左右交錯
        for (i in 0 until 12) tap(2_000L + i * 500L, if (i % 2 == 0) 0.3 else 0.7)
        // 8 秒：兩點同時（中間細線相連）
        tap(8_000, 0.25)
        tap(8_000, 0.75)
        // 9 秒：長按，另一邊點擊
        notes += HoldNote(9_000, 0.3, 1_500, importance = 0.5)
        tap(9_500, 0.7)
        tap(10_000, 0.7)
        tap(11_000, 0.5)
        // 12～13.5 秒：一條往下的畫線（不跨轉折點）
        notes += line(12_000, 0.30, 13_500, 0.60, 6)
        // 14～15.5 秒：下一趟往上的畫線
        notes += line(14_000, 0.72, 15_500, 0.45, 6)
        // 16.75～17.95、18～18.75 秒：在轉折點分成兩條，手指不放開接下去
        notes += line(16_750, 0.40, 17_950, 0.66, 5)
        notes += line(18_000, 0.66, 18_750, 0.80, 3)
        // 20 秒：長按 3 秒，長條超出下緣（邊上有「還有」箭頭）
        notes += HoldNote(20_000, 0.5, 3_000, importance = 0.5)
        tap(21_000, 0.2)
        tap(22_000, 0.8)
        // 24～32 秒：混合
        for (i in 0 until 8) {
            val t = 24_000L + i * 1_000L
            if (i % 4 == 0) {
                tap(t, 0.3)
                tap(t, 0.7)
            } else {
                tap(t, if (i % 2 == 0) 0.4 else 0.6)
            }
            if (i % 4 == 2) notes += HoldNote(t + 500, if (i % 2 == 0) 0.75 else 0.25, 400, importance = 0.5)
        }
        notes.sortBy { it.t }

        val beats = (0 until (RANGE_END_MS / 500).toInt()).map { it * 500L }
        return Chart(
            geometryVersion = Geometry.VERSION,
            timing = Timing(BPM, false, beats, beats.indices.filter { it % 4 == 0 }),
            sweep = JudgeLine.sweepFor(BPM, JudgeLine.chooseBeatsPerPass(BPM), originMs = 0),
            density = Density(1.0, notes.size),
            analyzed = listOf(AnalyzedSpan(RANGE_START_MS, RANGE_END_MS, "demo", 1)),
            notes = notes,
        )
    }

    /** 從 (t0, x0) 到 (t1, x1) 的畫線，線頭之後再放 [points] 個點，時間和 x 平均分 */
    private fun line(t0: Long, x0: Double, t1: Long, x1: Double, points: Int): LineNote = LineNote(
        t = t0,
        x = x0,
        points = (1..points).map { i ->
            val f = i.toDouble() / points
            LinePoint(t0 + ((t1 - t0) * f).toLong(), x0 + (x1 - x0) * f)
        },
        importance = 0.5,
    )
}
