package com.ruru.rubato.core.audio

import kotlin.math.abs

/**
 * 歌的時鐘（D-33）：給一個系統時間（和 `System.nanoTime()` 同一個時鐘），回傳那一刻耳朵聽到歌的第幾微秒。
 * 0 點是扣掉開頭偏移後的第一個樣本（D-30）。畫面用「這一格預計顯示的時間」問（D-21），判定用觸控事件的時間問（D-22）。
 */
fun interface SongClock {
    fun songTimeAt(nanoTime: Long): Long
}

/**
 * 時間模型的不可變快照：寫入執行緒算好後整個換掉，畫面和觸控執行緒只讀，不用鎖。
 * - 停住（[running] 為 false）：一律回傳同一個時間，用在暫停、時鐘鎖定前（D-33「時鐘鎖定前節奏點不能動」）。
 * - 走動：一條斜率 1 的直線，加上一段每秒修 [slewUsPerSecond] 的修正量，修到 0 為止。
 */
class ClockSnapshot private constructor(
    val running: Boolean,
    private val anchorNanos: Long,
    private val anchorSongUs: Long,
    private val correctionUs: Long,
    private val correctionStartNanos: Long,
    private val slewUsPerSecond: Long,
) : SongClock {

    override fun songTimeAt(nanoTime: Long): Long {
        if (!running) return anchorSongUs
        return anchorSongUs + (nanoTime - anchorNanos) / 1_000 + correctionAt(nanoTime)
    }

    /** 這個時間點還沒修完的量；修正開始前一律是整個量，之後每秒少 [slewUsPerSecond]。 */
    fun correctionAt(nanoTime: Long): Long {
        if (correctionUs == 0L) return 0
        val elapsed = nanoTime - correctionStartNanos
        if (elapsed <= 0) return correctionUs
        val remaining = abs(correctionUs) - elapsed / 1_000 * slewUsPerSecond / 1_000_000
        if (remaining <= 0) return 0
        return if (correctionUs > 0) remaining else -remaining
    }

    /** 換成新的直線，但從 [startNanos] 起保留 [correctionUs] 的差距，再慢慢修掉，畫面上看不到跳動。 */
    fun withCorrection(correctionUs: Long, startNanos: Long, slewUsPerSecond: Long): ClockSnapshot {
        check(running) { "frozen clock has no line to correct" }
        return ClockSnapshot(true, anchorNanos, anchorSongUs, correctionUs, startNanos, slewUsPerSecond)
    }

    companion object {
        fun frozen(songUs: Long) = ClockSnapshot(false, 0, songUs, 0, 0, 0)

        /** 系統時間 [anchorNanos] 時聽到 [anchorSongUs]，之後照系統時鐘前進。 */
        fun running(anchorNanos: Long, anchorSongUs: Long) =
            ClockSnapshot(true, anchorNanos, anchorSongUs, 0, 0, 0)
    }
}
