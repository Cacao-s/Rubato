package com.ruru.rubato.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ShortBuffer
import kotlin.random.Random

class DecoderOffsetTest {
    /** 模擬參考檔解出來的樣子：脈衝被抹成對稱的一小團，加一點雜訊。 */
    private fun referencePcm(frames: Int, pulseAt: Int, noise: Int = 30): ShortBuffer {
        val random = Random(3)
        val kernel = intArrayOf(-2_000, 4_000, 12_000, 24_000, 12_000, 4_000, -2_000)
        val data = ShortArray(frames * 2)
        for (f in 0 until frames) {
            var v = random.nextInt(-noise, noise + 1)
            val k = f - pulseAt + kernel.size / 2
            if (k in kernel.indices) v += kernel[k]
            data[f * 2] = v.toShort()
            data[f * 2 + 1] = v.toShort()
        }
        return ShortBuffer.wrap(data)
    }

    @Test
    fun findsSmearedPulse() {
        assertEquals(10_000, PulseLocator.locate(referencePcm(44_100, 10_000), 2))
        assertEquals(11_105, PulseLocator.locate(referencePcm(44_100, 11_105), 2))
    }

    @Test
    fun offsetIsFoundMinusExpected() {
        val found = PulseLocator.locate(referencePcm(44_100, 10_529), 2)!!
        assertEquals(529, PulseLocator.offsetFrames(found, expectedFrame = 10_000))
        assertEquals(-12, PulseLocator.offsetFrames(9_988, expectedFrame = 10_000))
    }

    @Test
    fun silenceOrNoiseIsInconclusive() {
        assertNull(PulseLocator.locate(ShortBuffer.wrap(ShortArray(2_000)), 2))
        val random = Random(5)
        val noise = ShortBuffer.wrap(ShortArray(20_000) { random.nextInt(-20_000, 20_000).toShort() })
        assertNull(PulseLocator.locate(noise, 2))
        assertNull(PulseLocator.locate(ShortBuffer.allocate(0), 2))
    }

    @Test
    fun remeasureWhenSystemOrDecoderChanges() {
        val stored = DecoderOffset("c2.android.mp3.decoder", sdk = 35, fingerprint = "a/b:15", offsetFrames = 0, measuredAt = 1L)
        assertTrue(stored.isValidFor("c2.android.mp3.decoder", 35, "a/b:15"))
        assertFalse(stored.isValidFor("c2.android.mp3.decoder", 36, "a/b:15"))
        assertFalse(stored.isValidFor("c2.android.mp3.decoder", 35, "a/b:16"))
        assertFalse(stored.isValidFor("OMX.google.mp3.decoder", 35, "a/b:15"))
    }
}
