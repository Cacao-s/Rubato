package com.ruru.rubato.core.calibration

import com.ruru.rubato.core.audio.HitSound
import com.ruru.rubato.core.audio.usToFrames

/**
 * 校正用的節拍（D-36）：歌的 0 點之後 [LEAD_US] 響第一拍，之後每 [CalibrationParams.BEAT_INTERVAL_US] 一拍，
 * 共 [BEAT_COUNT] 拍（比要點的次數多幾拍）。節拍聲和遊玩同一條路徑，量到的就是判定要扣的量。
 */
object CalibrationTrack {
    const val LEAD_US = 1_000_000L
    const val TAIL_US = 1_500_000L
    const val BEAT_COUNT = CalibrationParams.TAP_COUNT + CalibrationParams.EXTRA_BEATS

    fun beatTimeUs(index: Int): Long = LEAD_US + index * CalibrationParams.BEAT_INTERVAL_US

    val beatTimesMs: List<Double> get() = List(BEAT_COUNT) { beatTimeUs(it) / 1000.0 }

    /** 整段節拍的長度（微秒），播完之後時鐘還會走，上層自己決定什麼時候停 */
    val lengthUs: Long get() = beatTimeUs(BEAT_COUNT - 1) + TAIL_US

    /** 畫出整段節拍：16-bit 立體聲、左右交錯，從歌的 0 點開始 */
    fun render(sampleRate: Int, click: HitSound = HitSound.click(sampleRate)): ShortArray {
        require(click.sampleRate == sampleRate) { "click must be $sampleRate Hz" }
        val frames = usToFrames(lengthUs, sampleRate).toInt()
        val out = ShortArray(frames * 2)
        for (beat in 0 until BEAT_COUNT) {
            val start = usToFrames(beatTimeUs(beat), sampleRate).toInt()
            for (f in 0 until click.frameCount) {
                val at = start + f
                if (at >= frames) break
                for (c in 0..1) {
                    out[at * 2 + c] = (click.samples[f * 2 + c] * Short.MAX_VALUE).toInt().coerceIn(-32768, 32767).toShort()
                }
            }
        }
        return out
    }
}
