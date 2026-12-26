package com.ruru.rubato.core.audio

import com.ruru.rubato.core.analysis.Resampler

/**
 * Brings stereo sound down to 1/[factor] of its rate, a piece at a time. The filter is symmetric and centered,
 * so frame n of the output is frame n × [factor] of the input.
 */
class Decimator(private val factor: Int) {
    private val taps = Resampler(factor, 1, ZERO_CROSSINGS, ROLLOFF).filter()
    private val reach = taps.size / 2
    private var held = FloatArray(0)
    private var heldFrames = reach

    /** Interleaved output of the last call. */
    var out = FloatArray(0)
        private set

    /** Takes [frames] frames of [stereo] and returns how many are ready in [out]. The first [skipped] of them are left empty. */
    fun process(stereo: FloatArray, frames: Int, skipped: Long = 0): Int {
        val total = heldFrames + frames
        if (held.size < total * 2) held = held.copyOf(total * 2)
        System.arraycopy(stereo, 0, held, heldFrames * 2, frames * 2)
        val ready = if (total > 2 * reach) (total - 2 * reach - 1) / factor + 1 else 0
        if (out.size < ready * 2) out = FloatArray(ready * 2)
        for (n in minOf(skipped, ready.toLong()).toInt() until ready) filter(n * factor + reach, n * 2)
        val used = ready * factor
        System.arraycopy(held, used * 2, held, 0, (total - used) * 2)
        heldFrames = total - used
        return ready
    }

    /** The frames still held back when the song has ended. */
    fun finish(): Int = process(FloatArray(reach * 2), reach)

    private fun filter(center: Int, at: Int) {
        val held = held
        val taps = taps
        val middle = taps[reach]
        var left = held[center * 2] * middle
        var right = held[center * 2 + 1] * middle
        var before = center * 2 - 2
        var after = center * 2 + 2
        for (k in reach + 1 until taps.size) {
            val weight = taps[k]
            left += (held[before] + held[after]) * weight
            right += (held[before + 1] + held[after + 1]) * weight
            before -= 2
            after += 2
        }
        out[at] = left
        out[at + 1] = right
    }

    private companion object {
        const val ZERO_CROSSINGS = 24
        const val ROLLOFF = 0.92
    }
}
