package com.ruru.rubato.core.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class WaveformTest {
    private fun pcm(seconds: Int, rate: Int = 1000, startFrame: Long = 0, loudFromSecond: Int = Int.MAX_VALUE): DecodedPcm {
        val frames = seconds * rate
        val buffer = allocateDirectShorts(frames * DecodedPcm.CHANNELS)
        for (f in 0 until frames) {
            val value = if (f / rate >= loudFromSecond) 16_384 else 0
            buffer.put(f * 2, value.toShort())
            buffer.put(f * 2 + 1, value.toShort())
        }
        buffer.position(0)
        return DecodedPcm(rate, startFrame, buffer)
    }

    @Test
    fun `quiet part is zero and loud part is half scale`() {
        val peaks = Waveform.peaks(pcm(seconds = 4, loudFromSecond = 2), 0, 4_000, 4)
        assertEquals(0f, peaks[0], 1e-6f)
        assertEquals(0f, peaks[1], 1e-6f)
        assertEquals(0.5f, peaks[2], 1e-6f)
        assertEquals(0.5f, peaks[3], 1e-6f)
    }

    @Test
    fun `range outside the decoded audio is silent`() {
        val peaks = Waveform.peaks(pcm(seconds = 2, loudFromSecond = 0), 1_000, 5_000, 4)
        assertEquals(0.5f, peaks[0], 1e-6f)
        assertEquals(0f, peaks[2], 1e-6f)
        assertEquals(0f, peaks[3], 1e-6f)
    }

    @Test
    fun `empty range gives all zeros`() {
        assertEquals(0f, Waveform.peaks(pcm(2), 500, 500, 3)[1], 0f)
    }
}
