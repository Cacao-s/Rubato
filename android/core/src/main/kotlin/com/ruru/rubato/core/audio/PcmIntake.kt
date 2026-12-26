package com.ruru.rubato.core.audio

import java.io.IOException
import java.nio.FloatBuffer
import java.nio.ShortBuffer

/**
 * What a decoder's output goes through on its way to a [PcmTarget] (D-31): more than two channels are folded
 * into stereo, more than 48 kHz is brought down to 1/2, 1/4 or 1/8. [offsetFrames] counts frames of the decoder.
 */
class PcmIntake<T : PcmTarget>(
    val sampleRate: Int,
    channelCount: Int,
    private val order: ChannelOrder,
    offsetFrames: Long = 0,
    makeTarget: (sampleRate: Int, offsetFrames: Long) -> T,
) {
    private var weights: FloatArray? = null

    /** An MP3 can go from mono to stereo on its way. */
    var channelCount = 0
        set(value) {
            if (sampleRate !in SAMPLE_RATES || value !in 1..8) throw IOException("$value channels at $sampleRate Hz")
            weights = if (value > 2) order.weights(value) else null
            field = value
        }

    init {
        this.channelCount = channelCount
    }

    private val factor = (sampleRate + MAX_RATE - 1) / MAX_RATE
    val target = makeTarget(sampleRate / factor, offsetFrames / factor)
    private val decimator = if (factor > 1) Decimator(factor) else null
    private var stereo = FloatArray(0)

    val isComplete: Boolean get() = target.isComplete

    fun skip(frames: Long) = target.skip(frames / factor)

    /** Takes interleaved samples from position to limit. Returns true once nothing more is needed. */
    fun acceptPcm16(src: ShortBuffer): Boolean {
        if (weights == null && decimator == null) return target.acceptPcm16(src, channelCount)
        val samples = ShortArray(src.remaining()).also { src.duplicate().get(it) }
        return accept(samples.size / channelCount) { samples[it] / 32_767f }
    }

    fun acceptFloat(src: FloatBuffer): Boolean {
        if (weights == null && decimator == null) return target.acceptFloat(src, channelCount)
        val samples = FloatArray(src.remaining()).also { src.duplicate().get(it) }
        return accept(samples.size / channelCount) { samples[it] }
    }

    /** Takes the first [frames] frames of [samples], numbers of [bits] bits. */
    fun acceptInt(samples: IntArray, frames: Int, bits: Int): Boolean {
        if (bits == 16 && weights == null && decimator == null) {
            return target.acceptPcm16(ShortBuffer.wrap(ShortArray(frames * channelCount) { samples[it].toShort() }), channelCount)
        }
        val scale = 1f / ((1L shl bits - 1) - 1)
        return accept(frames) { samples[it] * scale }
    }

    /** The song has ended, or nothing more is needed. */
    fun finish(): T {
        if (decimator != null && !target.isComplete) deliver(decimator, decimator.finish())
        return target
    }

    private inline fun accept(frames: Int, read: (Int) -> Float): Boolean {
        if (stereo.size < frames * 2) stereo = FloatArray(frames * 2)
        val stereo = stereo
        val weights = weights
        for (frame in 0 until frames) {
            var left = 0f
            var right = 0f
            when {
                weights != null -> for (c in 0 until channelCount) {
                    val value = read(frame * channelCount + c)
                    left += value * weights[c * 2]
                    right += value * weights[c * 2 + 1]
                }
                channelCount == 2 -> { left = read(frame * 2); right = read(frame * 2 + 1) }
                else -> { left = read(frame); right = left }
            }
            stereo[frame * 2] = left
            stereo[frame * 2 + 1] = right
        }
        if (decimator == null) return target.acceptFloat(FloatBuffer.wrap(stereo, 0, frames * 2), 2)
        return deliver(decimator, decimator.process(stereo, frames, target.framesToSkip))
    }

    private fun deliver(decimator: Decimator, frames: Int) = target.acceptFloat(FloatBuffer.wrap(decimator.out, 0, frames * 2), 2)

    private companion object {
        const val MAX_RATE = 48_000
    }
}
