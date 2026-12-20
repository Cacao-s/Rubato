package com.ruru.rubato.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class HitMixerTest {
    private fun constant(value: Float, frames: Int) = HitSound(FloatArray(frames * 2) { value }, 48_000)

    @Test
    fun silenceWhenNothingTriggered() {
        val mixer = HitMixer()
        val out = ShortArray(64) { 123 }
        mixer.mix(out, 32)
        assertTrue(out.all { it == 0.toShort() })
    }

    @Test
    fun triggeredSoundStartsAtNextBatchAndEnds() {
        val mixer = HitMixer()
        mixer.trigger(constant(0.5f, 10))
        val out = ShortArray(16)
        mixer.mix(out, 8)
        assertTrue(out.all { it == floatToPcm16(0.5f) })
        assertEquals(1, mixer.activeVoices)
        mixer.mix(out, 8)
        for (f in 0 until 2) assertEquals(floatToPcm16(0.5f), out[f * 2])
        for (f in 2 until 8) assertEquals(0.toShort(), out[f * 2])
        assertEquals(0, mixer.activeVoices)
    }

    @Test
    fun overlappingSoundsAreSummed() {
        val mixer = HitMixer()
        val out = ShortArray(8)
        mixer.trigger(constant(0.25f, 100))
        mixer.mix(out, 4)
        mixer.trigger(constant(0.25f, 100), gain = 0.5f)
        mixer.mix(out, 4)
        assertEquals(floatToPcm16(0.375f), out[0])
        assertEquals(2, mixer.activeVoices)
    }

    @Test
    fun sumIsClippedInsteadOfWrappingAround() {
        val mixer = HitMixer()
        repeat(4) { mixer.trigger(constant(0.6f, 10)) }
        val out = ShortArray(8)
        mixer.mix(out, 4)
        assertEquals(Short.MAX_VALUE, out[0])
    }

    /** 同時最多 10 個點（WD-09）；超過上限時換掉播最久的。 */
    @Test
    fun oldestVoiceIsReplacedWhenFull() {
        val mixer = HitMixer(maxVoices = 2)
        val out = ShortArray(4)
        mixer.trigger(HitSound(FloatArray(200) { 0.1f }, 48_000))
        mixer.mix(out, 2)
        mixer.trigger(HitSound(FloatArray(200) { 0.2f }, 48_000))
        mixer.mix(out, 2)
        mixer.trigger(HitSound(FloatArray(200) { 0.4f }, 48_000))
        mixer.mix(out, 2)
        assertEquals(2, mixer.activeVoices)
        assertEquals(floatToPcm16(0.6f), out[0])
    }

    @Test
    fun clearStopsEverything() {
        val mixer = HitMixer()
        mixer.trigger(constant(0.5f, 100))
        mixer.mix(ShortArray(4), 2)
        mixer.trigger(constant(0.5f, 100))
        mixer.clear()
        val out = ShortArray(4) { 1 }
        mixer.mix(out, 2)
        assertTrue(out.all { it == 0.toShort() })
        assertEquals(0, mixer.activeVoices)
    }

    @Test
    fun triggersFromAnotherThreadAreNotLost() {
        val mixer = HitMixer(maxVoices = 64, maxPending = 64)
        val sound = constant(0.001f, 1_000_000)
        val threads = List(4) { Thread { repeat(10) { mixer.trigger(sound) } } }
        threads.forEach { it.start() }
        val out = ShortArray(2)
        while (threads.any { it.isAlive }) mixer.mix(out, 1)
        mixer.mix(out, 1)
        assertEquals(40, mixer.activeVoices)
    }

    @Test
    fun themeSoundIsConvertedToOutputRateAndStereo() {
        val mono = ShortArray(441) { 16_384 }
        val sound = HitSound.fromPcm16(mono, channelCount = 1, fromRate = 44_100, toRate = 48_000)
        assertEquals(48_000, sound.sampleRate)
        assertEquals(480, sound.frameCount)
        assertTrue(sound.samples.all { abs(it - 0.5f) < 1e-6f })
    }

    @Test
    fun linearResampleInterpolatesBetweenFrames() {
        val src = floatArrayOf(0f, 1f, 2f, 3f)
        val up = resampleLinear(src, channelCount = 1, fromRate = 1, toRate = 2)
        assertEquals(8, up.size)
        assertEquals(0.5f, up[1], 1e-6f)
        assertEquals(2.5f, up[5], 1e-6f)
        assertEquals(3f, up[7], 1e-6f)
    }

    @Test
    fun defaultClickIsShortAndDecays() {
        val click = HitSound.click(48_000)
        assertEquals(1_920, click.frameCount)
        val head = (0 until 200).maxOf { abs(click.samples[it * 2]) }
        val tail = (1_700 until 1_920).maxOf { abs(click.samples[it * 2]) }
        assertTrue(head > 0.3f)
        assertTrue(tail < 0.01f)
    }
}
