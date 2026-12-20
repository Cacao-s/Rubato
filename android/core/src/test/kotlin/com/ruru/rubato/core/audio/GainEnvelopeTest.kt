package com.ruru.rubato.core.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class GainEnvelopeTest {
    private val envelope = GainEnvelope.fadeInOut(
        inStartUs = 0,
        inEndUs = 1_000_000,
        outStartUs = 10_000_000,
        outEndUs = 11_000_000,
    )

    @Test
    fun interpolatesBetweenPointsAndHoldsEnds() {
        assertEquals(0f, envelope.gainAt(-5_000_000), 0f)
        assertEquals(0f, envelope.gainAt(0), 0f)
        assertEquals(0.25f, envelope.gainAt(250_000), 1e-6f)
        assertEquals(1f, envelope.gainAt(1_000_000), 0f)
        assertEquals(1f, envelope.gainAt(5_000_000), 0f)
        assertEquals(0.5f, envelope.gainAt(10_500_000), 1e-6f)
        assertEquals(0f, envelope.gainAt(20_000_000), 0f)
        assertEquals(1f, GainEnvelope.NONE.gainAt(123), 0f)
    }

    @Test
    fun appliesPerFrameToBothChannels() {
        val sr = 1_000
        val samples = ShortArray(20) { 10_000 }
        envelope.apply(samples, frames = 10, firstSongFrame = 500, sampleRate = sr)
        for (f in 0 until 10) {
            val expected = (10_000 * (500 + f) / 1_000.0).toInt().toShort()
            assertEquals(expected, samples[f * 2])
            assertEquals(expected, samples[f * 2 + 1])
        }
    }

    @Test
    fun leavesUnitySectionUntouched() {
        val samples = ShortArray(200) { (it * 37).toShort() }
        val copy = samples.copyOf()
        envelope.apply(samples, frames = 100, firstSongFrame = 2_000, sampleRate = 1_000)
        assertArrayEquals(copy, samples)
    }
}
