package com.ruru.rubato.core.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.FloatBuffer
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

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

    /** A song of an hour does not fit in memory: its waveform has to come from the pieces the decoder puts out. */
    @Test
    fun `an outline made in pieces is the waveform of the whole song`() {
        val rate = 44_100
        val song = allocateDirectShorts(rate * 6 * 2)
        for (i in 0 until song.capacity()) song.put(i, (Random(i / 9_000).nextInt(1, 30_000) * sin(i * 0.05)).toInt().toShort())
        for ((ms, buckets) in listOf(6_000L to 1_000, 4_321L to 7, 9_000L to 100, 1L to 1_000)) {
            for (piece in listOf(1, 97, 4_608)) {
                val outline = PcmOutline(rate, ms, buckets)
                var at = 0
                while (at < rate * 6) {
                    val count = minOf(piece, rate * 6 - at)
                    val part = song.duplicate().apply { position(at * 2).limit((at + count) * 2) }
                    if (outline.acceptPcm16(part, 2)) break
                    at += count
                }
                assertArrayEquals("$ms ms, $buckets, $piece", Waveform.peaks(DecodedPcm(rate, 0, song), 0, ms, buckets), outline.peaks, 0f)
                assertEquals(ms <= 6_000, outline.isComplete)
            }
        }
    }

    @Test
    fun `an outline fills up from the left and says how far it is`() {
        val outline = PcmOutline(1_000, 4_000, 4, offsetFrames = 500)
        outline.acceptFloat(FloatBuffer.wrap(FloatArray(2_500) { 0.5f }), 1)
        assertEquals(listOf(0.5f, 0.5f, 0f, 0f), outline.peaks.map { (it * 100).roundToInt() / 100f })
        assertEquals(0.5f, outline.progress, 0f)
    }
}
