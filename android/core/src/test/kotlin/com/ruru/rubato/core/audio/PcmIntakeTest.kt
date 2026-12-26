package com.ruru.rubato.core.audio

import java.io.IOException
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmIntakeTest {
    private fun intake(rate: Int, channels: Int, startUs: Long = 0, endUs: Long = 2_000_000, order: ChannelOrder = ChannelOrder.WAVE, offset: Long = 0) =
        PcmIntake(rate, channels, order, offset) { targetRate, targetOffset -> PcmRangeCollector(targetRate, startUs, endUs, targetOffset, ShortBuffer::allocate) }

    /** Mono input in pieces of [piece] frames. */
    private fun convert(rate: Int, startUs: Long = 0, endUs: Long = 2_000_000, piece: Int = 1_111, offset: Long = 0, sound: (Int) -> Double): DecodedPcm {
        val target = intake(rate, 1, startUs, endUs, offset = offset)
        var frame = 0
        while (frame < rate * 2 && !target.isComplete) {
            val count = minOf(piece, rate * 2 - frame)
            target.acceptFloat(FloatBuffer.wrap(FloatArray(count) { sound(frame + it).toFloat() }))
            frame += count
        }
        return target.finish().finish()
    }

    private fun pulse(distance: Int, rate: Int): Double =
        if (abs(distance) > 24) 0.0 else 0.4 * (1 + cos(PI * distance / 25)) * cos(2 * PI * distance * 2_500 / rate)

    private fun loudest(pcm: DecodedPcm) = (0 until pcm.frameCount).maxBy { abs(pcm.samples.get(it * 2).toInt()) }

    @Test
    fun timeZeroStaysWhereItIsAtEveryRate() {
        for ((rate, factor) in listOf(88_200 to 2, 96_000 to 2, 176_400 to 4, 192_000 to 4, 352_800 to 8, 384_000 to 8)) {
            val pcm = convert(rate) { pulse(it - rate / 2, rate) }
            assertEquals(rate / factor, pcm.sampleRate)
            assertEquals(rate * 2 / factor, pcm.frameCount)
            assertEquals("$rate Hz", rate / 2 / factor, loudest(pcm))
        }
    }

    @Test
    fun theDecoderOffsetIsCountedAtTheSourceRate() {
        assertEquals(24_000, loudest(convert(96_000, offset = 2_112) { pulse(it - 48_000 - 2_112, 96_000) }))
    }

    @Test
    fun aRangeAndTheSizeOfThePiecesDoNotChangeTheSamples() {
        val sound = { i: Int -> 0.5 * sin(i * 0.11) + 0.3 * sin(i * 0.007) }
        val whole = convert(96_000, sound = sound)
        val part = convert(96_000, startUs = 400_000, endUs = 1_600_000, piece = 97, sound = sound)
        assertEquals(usToFrames(400_000, 48_000), part.startFrame)
        assertEquals(57_600, part.frameCount)
        for (i in 0 until part.frameCount * 2) assertEquals(whole.samples.get(part.startFrame.toInt() * 2 + i), part.samples.get(i))
    }

    @Test
    fun whatIsHeardPassesAndWhatWouldFoldBackDoesNot() {
        fun level(hz: Double, rate: Int): Double {
            val pcm = convert(rate) { sin(2 * PI * hz * it / rate) * 0.9 }
            val power = (1_000 until pcm.frameCount - 1_000).map { (pcm.samples.get(it * 2) / 32_767.0).pow(2) }.average()
            return sqrt(power * 2) / 0.9
        }
        for (rate in listOf(88_200, 96_000, 192_000)) {
            assertEquals(1.0, level(1_000.0, rate), 0.002)
            assertEquals(1.0, level(16_000.0, rate), 0.01)
            assertTrue(level(30_000.0, rate) < 0.0002)
        }
    }

    @Test
    fun surroundKeepsItsSides() {
        fun folded(order: ChannelOrder, channels: Int, only: Int): Pair<Int, Int> {
            val target = intake(48_000, channels, order = order)
            target.acceptPcm16(ShortBuffer.wrap(ShortArray(channels * 10) { if (it % channels == only) 20_000 else 0 }))
            return target.finish().finish().samples.let { it.get(0).toInt() to it.get(1).toInt() }
        }
        val rightFront = listOf(ChannelOrder.WAVE to 1, ChannelOrder.VORBIS to 2, ChannelOrder.ALAC to 2)
        val center = listOf(ChannelOrder.WAVE to 2, ChannelOrder.VORBIS to 1, ChannelOrder.ALAC to 0)
        for ((order, channel) in rightFront) {
            val (left, right) = folded(order, 6, channel)
            assertEquals(0, left)
            assertTrue("$order", right > 10_000)
        }
        for ((order, channel) in center) {
            val (left, right) = folded(order, 6, channel)
            assertEquals(left, right)
            assertTrue("$order", left > 5_000)
        }
        for (order in ChannelOrder.entries) for (channels in 3..8) {
            val sum = (0 until channels).fold(0) { sum, only -> sum + folded(order, channels, only).first }
            assertEquals("$order $channels", if (channels > 4) 40_000 else 20_000, sum, 10)
        }
    }

    private fun assertEquals(message: String, expected: Int, actual: Int, delta: Int) =
        assertTrue("$message: expected $expected, got $actual", abs(expected - actual) <= delta)

    @Test
    fun aSongCanGoFromMonoToStereo() {
        val target = intake(44_100, 1)
        target.acceptPcm16(ShortBuffer.wrap(shortArrayOf(1, 2)))
        target.channelCount = 2
        target.acceptPcm16(ShortBuffer.wrap(shortArrayOf(3, 4, 5, 6)))
        val samples = target.finish().finish().samples
        assertEquals(listOf<Short>(1, 1, 2, 2, 3, 4, 5, 6), (0 until samples.limit()).map { samples.get(it) })
    }

    @Test
    fun wideSamplesAreRoundedTo16Bits() {
        val target = intake(48_000, 2)
        target.acceptInt(intArrayOf(0x7FFFFF, -0x7FFFFF, 0x400000, 0), 2, 24)
        val samples = target.finish().finish().samples
        assertEquals(listOf<Short>(32_767, -32_767, 16_384, 0), (0 until 4).map { samples.get(it) })
    }

    @Test
    fun absurdFormatsAreRefused() {
        for ((rate, channels) in listOf(0 to 2, -1 to 2, Int.MAX_VALUE to 2, 44_100 to 0, 44_100 to 9)) {
            assertThrows(IOException::class.java) { intake(rate, channels) }
        }
    }
}
