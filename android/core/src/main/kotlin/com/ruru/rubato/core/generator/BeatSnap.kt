package com.ruru.rubato.core.generator

import com.ruru.rubato.core.chart.Timing
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * 對齊拍子（D-49、WD-16）：吸到譜面的節拍格線，兩拍之間等分。
 * 修改畫面新加的點、長按的結尾、畫線的每個點都用這個；自動產生也用同一套格線。
 */
object BeatSnap {
    /** 可以選的細分：1 拍、1/2、1/3（三連音）、1/4 */
    val DIVISIONS: List<Int> = listOf(1, 2, 3, 4)

    /** D-49 的格線細到 1/4 拍；修改畫面預設吸幾分之一由畫面決定（design S8 預設 1/2） */
    const val FINEST_DIVISION = 4

    /** 吸到最近的格線。拍點不到 2 個時原樣回傳。第一拍之前、最後一拍之後用最邊上的拍長往外推。 */
    fun snap(timeMs: Long, beats: List<Long>, division: Int = FINEST_DIVISION): Long {
        require(division >= 1) { "division must be >= 1: $division" }
        if (beats.size < 2) return timeMs
        return BeatIndex(beats.toLongArray()).snap(timeMs, division)
    }
}

/** 吸到這份譜面的節拍格線（[BeatSnap.snap]） */
fun Timing.snap(timeMs: Long, division: Int = BeatSnap.FINEST_DIVISION): Long = BeatSnap.snap(timeMs, beats, division)

/** 節拍格線上的位置：拍點之間線性內插，兩端用最邊上的拍長往外推 */
internal class BeatIndex(private val beats: LongArray) {
    init {
        require(beats.size >= 2) { "need at least 2 beats" }
    }

    val size: Int get() = beats.size

    fun beatMs(index: Int): Long = beats[index]

    /** 時間 → 第幾拍（第 0 拍是 0.0，可以是負的或超過最後一拍） */
    fun position(timeMs: Double): Double {
        val n = beats.size
        if (timeMs <= beats[0]) return (timeMs - beats[0]) / (beats[1] - beats[0])
        if (timeMs >= beats[n - 1]) return (n - 1) + (timeMs - beats[n - 1]) / (beats[n - 1] - beats[n - 2])
        var low = 0
        var high = n - 1
        while (high - low > 1) {
            val mid = (low + high) ushr 1
            if (beats[mid] <= timeMs) low = mid else high = mid
        }
        return low + (timeMs - beats[low]) / (beats[low + 1] - beats[low])
    }

    /** 第幾拍 → 時間 */
    fun timeAt(position: Double): Double {
        val n = beats.size
        val i = floor(position).toInt()
        return when {
            i < 0 -> beats[0] + position * (beats[1] - beats[0])
            i >= n - 1 -> beats[n - 1] + (position - (n - 1)) * (beats[n - 1] - beats[n - 2])
            else -> beats[i] + (position - i) * (beats[i + 1] - beats[i])
        }
    }

    /** 這個時間所在那一拍的長度（毫秒） */
    fun beatLengthAt(timeMs: Double): Double {
        val i = floor(position(timeMs)).toInt().coerceIn(0, beats.size - 2)
        return (beats[i + 1] - beats[i]).toDouble()
    }

    fun snap(timeMs: Long, division: Int): Long {
        val position = position(timeMs.toDouble())
        return timeAt(Math.round(position * division).toDouble() / division).roundToLong()
    }

    /** 最近的 1/[division] 拍格線離這個時間幾毫秒 */
    fun distanceToGrid(timeMs: Long, division: Int): Double = kotlin.math.abs(snap(timeMs, division) - timeMs).toDouble()
}
