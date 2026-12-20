package com.ruru.rubato.core.difficulty

import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.TapNote
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 難度公式初版的參數（D-48、`research/tech-analysis.md`〈6. 難度 1～100〉〈初版公式〉）。
 * 全部是初值，**試玩原型校準**；改任何一個都要把 [Difficulty.FORMULA_VERSION] 加一（`game.derived_version` 跟著重算）。
 */
data class DifficultyParams(
    /** 點擊的負擔 */
    val tapLoad: Double = 1.0,
    /** 長按：頭 1.0，按住時每秒再加 0.4，最多算 2 秒 */
    val holdHeadLoad: Double = 1.0,
    val holdLoadPerSecond: Double = 0.4,
    val holdMaxSeconds: Double = 2.0,
    /** 畫線：頭 1.0，後面每個點 0.5 */
    val lineHeadLoad: Double = 1.0,
    val linePointLoad: Double = 0.5,
    /** 同時按 k 個（前後 30 ms 內的按下數，含自己）：每個乘 1 ＋ 0.25 × (k − 1) */
    val simultaneousWindowMs: Long = 30,
    val simultaneousBonus: Double = 0.25,
    /** 有長按正按著時，其他的點乘 1.2（少一根手指） */
    val holdingFactor: Double = 1.2,
    /** 每 0.5 秒一段，看這段結束前 2 秒內的負擔 */
    val segmentMs: Long = 500,
    val windowMs: Long = 2_000,
    /** 最密的幾段由大到小用 0.9 衰減加權平均（osu! 式） */
    val peakDecay: Double = 0.9,
    /** E ＝ 0.75 × E_peak ＋ 0.25 × E_avg */
    val peakWeight: Double = 0.75,
    /** D ＝ round(c × E^p)，限制在 1～100；初值 c ＝ 1、p ＝ 2（FFR 擬合，D ≈ E²） */
    val c: Double = 1.0,
    val p: Double = 2.0,
)

/**
 * 難度 1～100（F5、D-48、D-58 絕對刻度：100 約等於每秒 10 個有效節奏點）。
 * 輸入是範圍內、啟用中的點；加一個點難度不會變低，刪一個點不會變高。
 */
object Difficulty {
    /** 難度公式與計數規則的版本，存成 `game.derived_version` */
    const val FORMULA_VERSION = 1

    const val MIN = 1
    const val MAX = 100

    fun of(
        notes: List<Note>,
        rangeStartMs: Long,
        rangeEndMs: Long,
        params: DifficultyParams = DifficultyParams(),
    ): Int {
        val effective = effectiveDensity(notes, rangeStartMs, rangeEndMs, params)
        return (params.c * effective.pow(params.p)).roundToInt().coerceIn(MIN, MAX)
    }

    /** E：加權後的「每秒有效點數」 */
    fun effectiveDensity(
        notes: List<Note>,
        rangeStartMs: Long,
        rangeEndMs: Long,
        params: DifficultyParams = DifficultyParams(),
    ): Double {
        require(rangeEndMs > rangeStartMs) { "range end must be after start" }
        if (notes.isEmpty()) return 0.0
        val sorted = notes.sortedBy { it.t }
        val times = LongArray(sorted.size) { sorted[it].t }
        val loads = loads(sorted, times, params)

        val prefix = DoubleArray(loads.size + 1)
        for (i in loads.indices) prefix[i + 1] = prefix[i] + loads[i]
        val windowSeconds = params.windowMs / 1000.0
        val segments = ceil((rangeEndMs - rangeStartMs).toDouble() / params.segmentMs).toInt()
        val densities = DoubleArray(segments) { i ->
            val end = rangeStartMs + (i + 1) * params.segmentMs
            val from = upperBound(times, end - params.windowMs)
            val to = upperBound(times, end)
            (prefix[to] - prefix[from]) / windowSeconds
        }
        densities.sortDescending()
        var weighted = 0.0
        var weightSum = 0.0
        var weight = 1.0
        for (density in densities) {
            weighted += density * weight
            weightSum += weight
            weight *= params.peakDecay
        }
        val peak = weighted / weightSum
        val average = prefix[loads.size] / ((rangeEndMs - rangeStartMs) / 1000.0)
        return params.peakWeight * peak + (1 - params.peakWeight) * average
    }

    /** 每個物件的負擔，放在它按下的時間 */
    private fun loads(sorted: List<Note>, times: LongArray, params: DifficultyParams): DoubleArray {
        val holds = sorted.filterIsInstance<HoldNote>()
        var holdIndex = 0
        var latestHoldEnd = Long.MIN_VALUE
        return DoubleArray(sorted.size) { i ->
            val note = sorted[i]
            val base = when (note) {
                is TapNote -> params.tapLoad
                is HoldNote -> params.holdHeadLoad +
                    params.holdLoadPerSecond * minOf(note.durationMs / 1000.0, params.holdMaxSeconds)
                is LineNote -> params.lineHeadLoad + params.linePointLoad * note.points.size
            }
            val together = upperBound(times, note.t + params.simultaneousWindowMs) -
                lowerBound(times, note.t - params.simultaneousWindowMs)
            val simultaneous = 1 + params.simultaneousBonus * (together - 1)
            while (holdIndex < holds.size && holds[holdIndex].t < note.t) {
                latestHoldEnd = maxOf(latestHoldEnd, holds[holdIndex].endMs)
                holdIndex++
            }
            val holding = if (latestHoldEnd >= note.t) params.holdingFactor else 1.0
            base * simultaneous * holding
        }
    }

    /** 第一個 > value 的位置 */
    private fun upperBound(sorted: LongArray, value: Long): Int {
        var low = 0
        var high = sorted.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (sorted[mid] <= value) low = mid + 1 else high = mid
        }
        return low
    }

    /** 第一個 ≥ value 的位置 */
    private fun lowerBound(sorted: LongArray, value: Long): Int {
        var low = 0
        var high = sorted.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (sorted[mid] < value) low = mid + 1 else high = mid
        }
        return low
    }
}
