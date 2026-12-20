package com.ruru.rubato.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.random.Random

private const val SR = 44_100

/** 解碼器輸出的假資料：每個 frame 的左聲道記「第幾個 frame」（取餘數），右聲道記負的。 */
private fun leftOf(frame: Long): Short = (frame % 30_000).toShort()
private fun rightOf(frame: Long): Short = (-(frame % 30_000)).toShort()

private fun stereoOutput(frames: Int): ShortArray {
    val out = ShortArray(frames * 2)
    for (f in 0 until frames) {
        out[f * 2] = leftOf(f.toLong())
        out[f * 2 + 1] = rightOf(f.toLong())
    }
    return out
}

/** 照解碼器的樣子一批一批餵，批次大小隨機。 */
private fun feed(collector: PcmRangeCollector, data: ShortArray, channels: Int, random: Random = Random(7)): Boolean {
    var i = 0
    while (i < data.size) {
        val frames = random.nextInt(1, 1_500)
        val n = minOf(frames * channels, data.size - i)
        val buffer = ShortBuffer.wrap(data, i, n).slice()
        if (collector.acceptPcm16(buffer, channels)) return true
        i += n
    }
    return false
}

class PcmRangeCollectorTest {
    @Test
    fun keepsOnlyTheRequestedRangeCountingFramesFromFileStart() {
        val collector = PcmRangeCollector(SR, startUs = 1_000_000, endUs = 1_500_000, allocate = ShortBuffer::allocate)
        assertEquals(44_100, collector.startFrame)
        assertEquals(66_150, collector.endFrame)

        val done = feed(collector, stereoOutput(3 * SR), 2)
        assertTrue("stops once the range end is reached", done)

        val pcm = collector.finish("c2.android.mp3.decoder")
        assertEquals(SR, pcm.sampleRate)
        assertEquals(22_050, pcm.frameCount)
        assertEquals(1_000_000, pcm.startUs)
        assertEquals(1_500_000, pcm.endUs)
        assertEquals("c2.android.mp3.decoder", pcm.decoderName)
        for (f in 0 until pcm.frameCount) {
            val source = 44_100L + f
            assertEquals(leftOf(source), pcm.samples.get(f * 2))
            assertEquals(rightOf(source), pcm.samples.get(f * 2 + 1))
        }
    }

    @Test
    fun batchSizesDoNotChangeTheResult() {
        val data = stereoOutput(2 * SR)
        val a = PcmRangeCollector(SR, 250_000, 1_250_000, allocate = ShortBuffer::allocate)
        val b = PcmRangeCollector(SR, 250_000, 1_250_000, allocate = ShortBuffer::allocate)
        feed(a, data, 2, Random(1))
        feed(b, data, 2, Random(99))
        assertEquals(a.finish().samples, b.finish().samples)
    }

    /** D-30：自我檢查量到解碼器少扣了 1,105 個 frame，0 點往後移。 */
    @Test
    fun positiveDecoderOffsetShiftsZeroPointLater() {
        val collector = PcmRangeCollector(SR, 0, 100_000, offsetFrames = 1_105, allocate = ShortBuffer::allocate)
        feed(collector, stereoOutput(SR), 2)
        val pcm = collector.finish()
        assertEquals(4_410, pcm.frameCount)
        assertEquals(leftOf(1_105), pcm.samples.get(0))
        assertEquals(leftOf(1_105 + 4_409), pcm.samples.get(4_409 * 2))
    }

    /** 解碼器多扣了：0 點前面那段沒有資料，補靜音。 */
    @Test
    fun negativeDecoderOffsetPadsSilenceAtStart() {
        val collector = PcmRangeCollector(SR, 0, 10_000, offsetFrames = -100, allocate = ShortBuffer::allocate)
        feed(collector, stereoOutput(SR), 2)
        val pcm = collector.finish()
        assertEquals(441, pcm.frameCount)
        for (f in 0 until 100) {
            assertEquals(0.toShort(), pcm.samples.get(f * 2))
            assertEquals(0.toShort(), pcm.samples.get(f * 2 + 1))
        }
        assertEquals(leftOf(0), pcm.samples.get(100 * 2))
        assertEquals(leftOf(340), pcm.samples.get(440 * 2))
    }

    @Test
    fun monoIsCopiedToBothChannels() {
        val mono = ShortArray(SR) { (it % 1_000).toShort() }
        val collector = PcmRangeCollector(SR, 500_000, 600_000, allocate = ShortBuffer::allocate)
        feed(collector, mono, 1)
        val pcm = collector.finish()
        assertEquals(4_410, pcm.frameCount)
        for (f in 0 until pcm.frameCount) {
            val expected = ((22_050 + f) % 1_000).toShort()
            assertEquals(expected, pcm.samples.get(f * 2))
            assertEquals(expected, pcm.samples.get(f * 2 + 1))
        }
    }

    @Test
    fun floatOutputIsConvertedTo16Bit() {
        val collector = PcmRangeCollector(48_000, 0, 1_000, allocate = ShortBuffer::allocate)
        val data = FloatArray(96) { i -> if (i % 2 == 0) 0.5f else -2f }
        assertTrue(collector.acceptFloat(FloatBuffer.wrap(data), 2))
        val pcm = collector.finish()
        assertEquals(48, pcm.frameCount)
        assertEquals(16_384.toShort(), pcm.samples.get(0))
        assertEquals((-32_767).toShort(), pcm.samples.get(1))
    }

    @Test
    fun songShorterThanRangeKeepsWhatWasDecoded() {
        val collector = PcmRangeCollector(SR, 500_000, 5_000_000, allocate = ShortBuffer::allocate)
        assertFalse(feed(collector, stereoOutput(SR), 2))
        assertFalse(collector.isComplete)
        val pcm = collector.finish()
        assertEquals(SR - 22_050, pcm.frameCount)
        assertEquals(leftOf(22_050), pcm.samples.get(0))
    }

    @Test
    fun progressFollowsDecoderPositionUpToRangeEnd() {
        val collector = PcmRangeCollector(SR, 1_000_000, 2_000_000, allocate = ShortBuffer::allocate)
        assertEquals(0f, collector.progress, 0f)
        collector.acceptPcm16(ShortBuffer.wrap(stereoOutput(SR)), 2)
        assertEquals(0.5f, collector.progress, 0.001f)
        collector.acceptPcm16(ShortBuffer.wrap(stereoOutput(SR)), 2)
        assertEquals(1f, collector.progress, 0f)
        assertTrue(collector.isComplete)
    }

    @Test
    fun directBufferIsUsedByDefault() {
        val collector = PcmRangeCollector(SR, 0, 1_000_000)
        assertTrue(collector.finish().samples.isDirect)
    }

    @Test
    fun usAndFramesRoundTripAtCommonRates() {
        assertEquals(44_100, usToFrames(1_000_000, 44_100))
        assertEquals(1_000_000, framesToUs(44_100, 44_100))
        assertEquals(22, framesToUs(1, 44_100))
        assertEquals(-1, usToFrames(-1, 44_100))
        assertEquals(-48_000, usToFrames(-1_000_000, 48_000))
        assertEquals(-21, framesToUs(-1, 48_000))
    }
}
