package com.ruru.rubato.core.calibration

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 延遲校正的參數（D-36）。標「原型再定」的數字是自己訂的，沒有業界出處。
 * [OFFSET_MIN_MS]、[OFFSET_MAX_MS]、[OFFSET_STEP_MS] 是 design S10 手動微調的範圍與步進。
 */
object CalibrationParams {
    /** 每分鐘幾拍（D-36：100～120，原型再定） */
    const val BPM = 110

    /** 點幾下（D-36） */
    const val TAP_COUNT = 12

    /** 前幾下是預備，不算（D-36） */
    const val WARMUP_TAPS = 4

    /** 節拍聲比要點的次數多幾拍，玩家晚一點跟上也湊得滿 */
    const val EXTRA_BEATS = 4

    /** 離中位數超過這麼多的點丟掉（原型再定） */
    const val OUTLIER_MS = 100.0

    /** 留下的點散開的程度（MAD 換算成標準差）超過這個就請玩家重來（原型再定） */
    const val MAX_SPREAD_MS = 50.0

    /** 丟掉離群值後至少要剩幾下（原型再定） */
    const val MIN_KEPT = 5

    const val OFFSET_MIN_MS = -200
    const val OFFSET_MAX_MS = 800
    const val OFFSET_STEP_MS = 5

    const val BEAT_INTERVAL_US: Long = 60_000_000L / BPM
}

sealed interface CalibrationResult {
    /** [offsetMs] 已經限制在 −200～+800；[spreadMs] 是留下的點的散開程度，給除錯看 */
    data class Success(val offsetMs: Int, val spreadMs: Double) : CalibrationResult

    /** 點得不太穩（design S10 錯誤） */
    data object TooScattered : CalibrationResult

    /** 點的次數不夠 */
    data object NotEnoughTaps : CalibrationResult
}

fun clampOffset(offsetMs: Int): Int = offsetMs.coerceIn(CalibrationParams.OFFSET_MIN_MS, CalibrationParams.OFFSET_MAX_MS)

/** 手動微調：往＋或－走 [steps] 格，每格 5 ms，停在範圍內 */
fun stepOffset(offsetMs: Int, steps: Int): Int = clampOffset(offsetMs + steps * CalibrationParams.OFFSET_STEP_MS)

/**
 * 把每一下點擊配到最近的一拍，回傳「點的時間 − 那一拍的時間」（毫秒，依點的順序）。
 * 離最近一拍超過半拍的不算；同一拍被點兩次，只留離拍點比較近的那一下。
 */
fun matchTapsToBeats(tapTimesMs: List<Double>, beatTimesMs: List<Double>): List<Double> {
    if (beatTimesMs.isEmpty()) return emptyList()
    val halfInterval = CalibrationParams.BEAT_INTERVAL_US / 2000.0
    val bestByBeat = HashMap<Int, Pair<Int, Double>>()
    tapTimesMs.forEachIndexed { tapIndex, tap ->
        var beat = 0
        for (i in beatTimesMs.indices) if (abs(tap - beatTimesMs[i]) < abs(tap - beatTimesMs[beat])) beat = i
        val diff = tap - beatTimesMs[beat]
        if (abs(diff) > halfInterval) return@forEachIndexed
        val current = bestByBeat[beat]
        if (current == null || abs(diff) < abs(current.second)) bestByBeat[beat] = tapIndex to diff
    }
    return bestByBeat.values.sortedBy { it.first }.map { it.second }
}

/**
 * 從每一下的偏差（點的時間 − 拍點的時間，晚為正）算出延遲值（D-36）：
 * 前 [CalibrationParams.WARMUP_TAPS] 下不算、丟掉離中位數太遠的、取中位數。
 */
fun estimateOffset(tapOffsetsMs: List<Double>): CalibrationResult {
    val counted = tapOffsetsMs.drop(CalibrationParams.WARMUP_TAPS)
    if (counted.size < CalibrationParams.MIN_KEPT) return CalibrationResult.NotEnoughTaps
    val firstMedian = median(counted)
    val kept = counted.filter { abs(it - firstMedian) <= CalibrationParams.OUTLIER_MS }
    if (kept.size < CalibrationParams.MIN_KEPT) return CalibrationResult.TooScattered
    val center = median(kept)
    val spread = 1.4826 * median(kept.map { abs(it - center) })
    if (spread > CalibrationParams.MAX_SPREAD_MS) return CalibrationResult.TooScattered
    return CalibrationResult.Success(clampOffset(center.roundToInt()), spread)
}

internal fun median(values: List<Double>): Double {
    val sorted = values.sorted()
    val n = sorted.size
    return if (n % 2 == 1) sorted[n / 2] else (sorted[n / 2 - 1] + sorted[n / 2]) / 2
}
