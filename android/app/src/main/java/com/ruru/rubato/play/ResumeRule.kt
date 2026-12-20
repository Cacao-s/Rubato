package com.ruru.rubato.play

import com.ruru.rubato.core.geometry.TPre

/**
 * 暫停後按「繼續」要倒回到哪裡（F3、design S6〈操作〉）：
 * - 倒回一趟判定線的時間（T_pre），最少 2 秒。
 * - 暫停時有正在按的長按、畫線：倒回到它開始之前（同樣再留 T_pre、最少 2 秒），不然很長的長條回不到開頭。
 * - 不會超過這一局的起點（前導的開頭）。
 *
 * 時間都是歌的毫秒。之後規則要搬進 `:core` 的話，這個檔整個搬過去。
 */
object ResumeRule {
    const val MIN_REWIND_MS = 2_000.0

    /** 繼續時倒數幾拍（design：3、2、1） */
    const val COUNTDOWN_BEATS = 3

    fun rewindMs(sweepPeriodMs: Long, tPre: TPre): Double = maxOf(tPre.passes * sweepPeriodMs, MIN_REWIND_MS)

    /**
     * @param pauseMs 暫停那一刻聽到的歌曲時間
     * @param activeStartsMs 暫停時正在按的長按、畫線的開始時間（判定時間 `t`）
     * @param sessionStartMs 這一局的起點（前導的開頭）
     */
    fun resumeFromMs(
        pauseMs: Double,
        sweepPeriodMs: Long,
        tPre: TPre,
        activeStartsMs: Collection<Long>,
        sessionStartMs: Double,
    ): Double {
        val rewind = rewindMs(sweepPeriodMs, tPre)
        var target = pauseMs - rewind
        for (start in activeStartsMs) target = minOf(target, start - rewind)
        return maxOf(target, sessionStartMs)
    }

    /** 繼續後倒數到暫停的地方：還剩幾拍（3、2、1），不在倒數中是 0 */
    fun countdownAt(nowMs: Double, resumeEndMs: Double, beatMs: Double): Int {
        if (nowMs >= resumeEndMs || beatMs <= 0) return 0
        val remaining = resumeEndMs - nowMs
        if (remaining > COUNTDOWN_BEATS * beatMs) return 0
        return kotlin.math.ceil(remaining / beatMs).toInt().coerceIn(1, COUNTDOWN_BEATS)
    }
}
