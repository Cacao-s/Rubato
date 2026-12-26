package com.ruru.rubato.core.audio

import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.abs

/** 畫波形用的峰值（S3、S8、S31）：把 [fromMs, toMs) 切成 [buckets] 格，每格取左聲道的最大振幅（0～1）。 */
object Waveform {
    internal const val STRIDE = 32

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

/** The peaks of [0, [toMs]) made while a song is decoded. None of the sound is kept; the result is that of [Waveform.peaks]. */
class PcmOutline(sampleRate: Int, toMs: Long, buckets: Int, offsetFrames: Long = 0) : PcmTarget {
    /** Fills up from the start. */
    val peaks = FloatArray(buckets)
    private val total = toMs * sampleRate / 1000
    private var position = -offsetFrames
    private var next = 0L
    private var bucket = 0
    private var peak = 0

    override val isComplete: Boolean get() = bucket >= peaks.size
    override val progress: Float get() = if (isComplete || total <= 0) 1f else (position.toFloat() / total).coerceIn(0f, 1f)
    override val framesToSkip: Long get() = (next - position).coerceAtLeast(0)

    override fun skip(frames: Long) {
        position += frames
    }

    override fun acceptPcm16(src: ShortBuffer, channelCount: Int): Boolean =
        accept(src.remaining() / channelCount) { src.get(src.position() + it * channelCount) }

    override fun acceptFloat(src: FloatBuffer, channelCount: Int): Boolean =
        accept(src.remaining() / channelCount) { floatToPcm16(src.get(src.position() + it * channelCount)) }

    private inline fun accept(frames: Int, left: (frame: Int) -> Short): Boolean {
        val end = position + frames
        while (bucket < peaks.size) {
            val last = total * (bucket + 1) / peaks.size
            while (next < last && next < end) {
                if (next >= position) peak = maxOf(peak, abs(left((next - position).toInt()).toInt()))
                next += Waveform.STRIDE
            }
            peaks[bucket] = peak / 32768f
            if (next < last) break
            next = last
            peak = 0
            bucket++
        }
        position = end
        return isComplete
    }
}
