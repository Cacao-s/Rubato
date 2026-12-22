package com.ruru.rubato.core.generator

import com.ruru.rubato.core.analysis.OnsetBand
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.yAt
import com.ruru.rubato.core.generator.Fixtures.assertPlayable
import com.ruru.rubato.core.generator.Fixtures.grid
import com.ruru.rubato.core.generator.Fixtures.onset
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** 左右位置要用到整個遊玩區（2026-12-22 實機試玩發現都擠在中間）；用真實密度（160 BPM、每 10 秒約 40 個點）檢查分布 */
class PlacementSpreadTest {
    private val bpm = 160.0
    private val beat = 375L
    private val start = 2_000L
    private val end = 62_000L

    /** 沒有人聲的歌：每拍大鼓、第 2、4 拍小鼓、每半拍 hi-hat、小節頭較強 */
    private fun drumInput(): AnalysisInput {
        val onsets = ArrayList<com.ruru.rubato.core.analysis.Onset>()
        var t = 0L
        var n = 0
        while (t < end + 8 * beat) {
            onsets += onset(t, OnsetBand.LOW, if (n % 4 == 0) 9f else 5f)
            if (n % 2 == 1) onsets += onset(t, OnsetBand.MID, 5f)
            if (n % 2 == 0) onsets += onset(t + beat / 2, OnsetBand.MID, 4f)
            onsets += onset(t, OnsetBand.HIGH, 3f)
            onsets += onset(t + beat / 2, OnsetBand.HIGH, 3f)
            onsets += onset(t, OnsetBand.FULL, 6f)
            t += beat
            n++
        }
        return AnalysisInput(onsets, grid(bpm = bpm, untilMs = end + 8 * beat))
    }

    private fun generate(): Chart {
        val result = ChartGenerator.generate(drumInput(), start, end)
        assertPlayable(result.chart, start, end)
        return result.chart
    }

    private fun quantile(sorted: List<Double>, q: Double): Double = sorted[((sorted.size - 1) * q).toInt()]

    private fun xsOf(notes: List<Note>): List<Double> = notes.map { it.x }.sorted()

    @Test
    fun realisticDensityStaysRealistic() {
        val enabled = generate().notes.filter { it.enabled }
        val per10s = enabled.size / ((end - start) / 10_000.0)
        assertTrue("每 10 秒 $per10s 個", per10s in 30.0..45.0)
    }

    @Test
    fun enabledNotesUseTheWholeWidth() {
        val xs = xsOf(generate().notes.filter { it.enabled })
        val width = Geometry.X_MAX - Geometry.X_MIN
        val iqr = quantile(xs, 0.75) - quantile(xs, 0.25)
        val range = quantile(xs, 0.95) - quantile(xs, 0.05)
        println("spread: n=${xs.size} iqr=$iqr range=$range min=${xs.first()} max=${xs.last()}")
        assertTrue("四分位距 $iqr", iqr >= MIN_IQR_RATIO * width)
        assertTrue("第 5～95 百分位距離 $range", range >= MIN_RANGE_RATIO * width)
        assertTrue("最左 ${xs.first()}", xs.first() <= Geometry.X_MIN + EDGE_REACH * width)
        assertTrue("最右 ${xs.last()}", xs.last() >= Geometry.X_MAX - EDGE_REACH * width)
    }

    @Test
    fun sungMelodyAlsoUsesTheWidth() {
        val random = kotlin.random.Random(7)
        var midi = 64
        val melody = (start until end step beat).map { t ->
            midi = (midi + random.nextInt(-4, 5)).coerceIn(55, 74)
            Fixtures.note(t, 300, midi)
        }
        val input = AnalysisInput(Fixtures.onsetsFor(melody), grid(bpm = bpm, untilMs = end + 8 * beat), melody, listOf(Fixtures.vocal(0, end + 8 * beat)))
        val chart = ChartGenerator.generate(input, start, end).chart
        assertPlayable(chart, start, end)
        val xs = xsOf(chart.notes.filter { it.enabled })
        val width = Geometry.X_MAX - Geometry.X_MIN
        val iqr = quantile(xs, 0.75) - quantile(xs, 0.25)
        val range = quantile(xs, 0.95) - quantile(xs, 0.05)
        println("sung spread: n=${xs.size} iqr=$iqr range=$range")
        assertTrue("四分位距 $iqr", iqr >= SUNG_MIN_IQR_RATIO * width)
        assertTrue("第 5～95 百分位距離 $range", range >= SUNG_MIN_RANGE_RATIO * width)
    }

    @Test
    fun noteBinsAreAllUsed() {
        val xs = xsOf(generate().notes.filter { it.enabled })
        val width = Geometry.X_MAX - Geometry.X_MIN
        val bins = IntArray(BINS)
        for (x in xs) bins[(((x - Geometry.X_MIN) / width) * BINS).toInt().coerceIn(0, BINS - 1)]++
        println("bins: ${bins.toList()}")
        assertTrue("每一格至少 ${MIN_BIN_SHARE * 100}%：${bins.toList()}", bins.all { it >= MIN_BIN_SHARE * xs.size })
    }

    @Test
    fun overlapsStayRareAndShallow() {
        val chart = generate()
        val enabled = chart.notes.filter { it.enabled }.filterIsInstance<TapNote>()
        val lead = chart.sweep.periodMs.toDouble()
        var pairs = 0
        var overlapping = 0
        var deepest = 0.0
        for (i in enabled.indices) {
            var j = i + 1
            while (j < enabled.size && enabled[j].t - enabled[i].t < lead) {
                val a = enabled[i]
                val b = enabled[j]
                val ya = chart.sweep.yAt(a.t)
                val yb = chart.sweep.yAt(b.t)
                val distance = hypot((a.x - b.x) * Geometry.ASPECT, ya - yb)
                val depth = 1.0 - distance / (2 * Geometry.NOTE_RADIUS)
                pairs++
                if (depth > 0) overlapping++
                deepest = maxOf(deepest, depth)
                j++
            }
        }
        val share = overlapping.toDouble() / pairs
        println("overlap: pairs=$pairs overlapping=$overlapping share=$share deepest=$deepest")
        assertTrue("同時在畫面上的點對有 ${share * 100}% 疊到", share <= MAX_OVERLAP_SHARE)
        assertTrue("最深疊 $deepest", deepest <= MAX_OVERLAP_DEPTH)
    }

    @Test
    fun neighboursAreReachable() {
        val enabled = generate().notes.filter { it.enabled }.sortedBy { it.t }
        val jumps = ArrayList<Double>()
        val speeds = ArrayList<Double>()
        for ((a, b) in enabled.zipWithNext()) {
            if (b.t - a.endMs <= 30) continue
            val lastX = (a as? LineNote)?.points?.lastOrNull()?.x ?: a.x
            val jump = abs(b.x - lastX)
            jumps += jump
            speeds += jump / ((b.t - a.endMs) / 1000.0)
        }
        jumps.sort()
        speeds.sort()
        println("jump: median=${quantile(jumps, 0.5)} p90=${quantile(jumps, 0.9)} max=${jumps.last()}; speed p50=${quantile(speeds, 0.5)} p90=${quantile(speeds, 0.9)} max=${speeds.last()}")
        assertTrue("跳動中位數 ${quantile(jumps, 0.5)}", quantile(jumps, 0.5) <= MAX_MEDIAN_JUMP)
        assertTrue("跳動 p90 ${quantile(jumps, 0.9)}", quantile(jumps, 0.9) <= MAX_P90_JUMP)
        assertTrue("移動速度 p90 ${quantile(speeds, 0.9)}", quantile(speeds, 0.9) <= MAX_P90_SPEED)
    }

    companion object {
        /** 四分位距至少佔遊玩區可放寬度的 40%（現況約 10%；均勻分布是 50%） */
        const val MIN_IQR_RATIO = 0.4

        /** 第 5～95 百分位距離至少 75% */
        const val MIN_RANGE_RATIO = 0.75

        /** 有旋律時左右跟著音高走，散得沒那麼開：四分位距至少 25%、第 5～95 百分位距離至少 50% */
        const val SUNG_MIN_IQR_RATIO = 0.25
        const val SUNG_MIN_RANGE_RATIO = 0.5

        /** 最左、最右的點要進到邊緣 10% 以內 */
        const val EDGE_REACH = 0.1

        /** 把寬度切 5 格，每一格至少有 8% 的點 */
        const val BINS = 5
        const val MIN_BIN_SHARE = 0.08

        /** 同時在畫面上（一趟內）的點對，圓疊到的不超過 10%，疊到的最深不超過直徑的 10%（硬條件是 25%，現況 < 1%） */
        const val MAX_OVERLAP_SHARE = 0.1
        const val MAX_OVERLAP_DEPTH = 0.1

        /** 相鄰兩點的左右距離（寬度的比例）：中位數 ≤ 0.3、p90 ≤ 0.6；速度 p90 ≤ 2 個寬度／秒 */
        const val MAX_MEDIAN_JUMP = 0.3
        const val MAX_P90_JUMP = 0.6
        const val MAX_P90_SPEED = 2.0
    }
}
