package com.ruru.rubato.core.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.nio.ShortBuffer

class PcmReaderTest {
    /** 歌的第 100～104 個 frame，左聲道記 frame 編號、右聲道記負的。 */
    private val pcm = DecodedPcm(
        sampleRate = 1_000,
        startFrame = 100,
        samples = ShortBuffer.wrap(shortArrayOf(100, -100, 101, -101, 102, -102, 103, -103, 104, -104)),
    )

    private fun read(first: Long, frames: Int): ShortArray {
        val out = ShortArray(frames * 2) { 9 }
        PcmReader(pcm).read(first, frames, out)
        return out
    }

    @Test
    fun readsInsideTheRange() {
        assertArrayEquals(shortArrayOf(101, -101, 102, -102), read(101, 2))
    }

    @Test
    fun padsSilenceBeforeStartAndAfterEnd() {
        assertArrayEquals(shortArrayOf(0, 0, 0, 0, 100, -100, 101, -101), read(98, 4))
        assertArrayEquals(shortArrayOf(103, -103, 104, -104, 0, 0), read(103, 3))
        assertArrayEquals(shortArrayOf(0, 0, 100, -100, 101, -101, 102, -102, 103, -103, 104, -104, 0, 0), read(99, 7))
    }

    @Test
    fun fullySilentOutsideTheRange() {
        assertArrayEquals(ShortArray(6), read(-2_000, 3))
        assertArrayEquals(ShortArray(6), read(105, 3))
    }

    @Test
    fun repeatedReadsDoNotDisturbEachOther() {
        val reader = PcmReader(pcm)
        val a = ShortArray(2)
        val b = ShortArray(2)
        reader.read(104, 1, a)
        reader.read(100, 1, b)
        assertArrayEquals(shortArrayOf(104, -104), a)
        assertArrayEquals(shortArrayOf(100, -100), b)
        assertArrayEquals(shortArrayOf(100, -100), shortArrayOf(pcm.samples.get(0), pcm.samples.get(1)))
    }
}
