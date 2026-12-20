package com.ruru.rubato.core.audio

import java.nio.ShortBuffer
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 解碼器修正值（D-30 自我檢查的結果，存在 `rubato_device` 的 `decoder_offset_v1`，data-model）。
 * [offsetFrames]：參考檔的脈衝實際落點減掉預期落點；正數代表解碼器少扣了開頭，0 點要往後移這麼多。
 */
data class DecoderOffset(
    val decoderName: String,
    val sdk: Int,
    val fingerprint: String,
    val offsetFrames: Long,
    val measuredAt: Long,
) {
    /** Android 版本、系統版本或解碼器名稱變了，就要重新量。 */
    fun isValidFor(decoderName: String, sdk: Int, fingerprint: String): Boolean =
        this.decoderName == decoderName && this.sdk == sdk && this.fingerprint == fingerprint
}

/** 在參考檔解出來的 PCM 裡找脈衝（D-30）。 */
object PulseLocator {

    /**
     * 回傳左右相加後絕對值最大的 frame；最大值不夠大、或不夠突出（峰值／均方根）時回 null，代表這次量不準、不要存。
     * MP3 會把脈衝抹開成一小團，但峰值位置在原本的位置附近，誤差遠小於判定的毫秒級。
     */
    fun locate(
        pcm: ShortBuffer,
        channelCount: Int,
        minPeak: Int = 8_192,
        minPeakToRms: Double = 8.0,
    ): Int? {
        val frames = pcm.remaining() / channelCount
        if (frames == 0) return null
        val base = pcm.position()
        var peakFrame = -1
        var peak = 0
        var sumSquares = 0.0
        for (f in 0 until frames) {
            var mixed = 0
            for (c in 0 until channelCount) mixed += pcm.get(base + f * channelCount + c).toInt()
            val value = abs(mixed / channelCount)
            sumSquares += value.toDouble() * value
            if (value > peak) {
                peak = value
                peakFrame = f
            }
        }
        if (peak < minPeak) return null
        val rms = sqrt(sumSquares / frames)
        if (rms > 0 && peak / rms < minPeakToRms) return null
        return peakFrame
    }

    /** 修正值 ＝ 實際落點 − 預期落點。 */
    fun offsetFrames(foundFrame: Int, expectedFrame: Int): Long = (foundFrame - expectedFrame).toLong()
}
