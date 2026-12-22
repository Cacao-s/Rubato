package com.ruru.rubato.core.audio

import kotlin.math.abs

/** 畫波形用的峰值（S3、S8、S31）：把 [fromMs, toMs) 切成 [buckets] 格，每格取左聲道的最大振幅（0～1）。 */
object Waveform {
    private const val STRIDE = 32

    fun peaks(pcm: DecodedPcm, fromMs: Long, toMs: Long, buckets: Int): FloatArray {
        require(buckets > 0) { "buckets must be positive: $buckets" }
        val peaks = FloatArray(buckets)
        if (toMs <= fromMs) return peaks
        val samples = pcm.samples.duplicate()
        val from = fromMs * pcm.sampleRate / 1000 - pcm.startFrame
        val total = (toMs - fromMs) * pcm.sampleRate / 1000
        for (b in 0 until buckets) {
            val first = from + total * b / buckets
            val last = from + total * (b + 1) / buckets
            var peak = 0
            var f = first.coerceAtLeast(0)
            while (f < last && f < pcm.frameCount) {
                val v = abs(samples.get((f * DecodedPcm.CHANNELS).toInt()).toInt())
                if (v > peak) peak = v
                f += STRIDE
            }
            peaks[b] = peak / 32768f
        }
        return peaks
    }
}
