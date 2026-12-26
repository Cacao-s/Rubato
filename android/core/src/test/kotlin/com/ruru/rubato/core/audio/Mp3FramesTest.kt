package com.ruru.rubato.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class Mp3FramesTest {
    private val songs = listOf("44100_lame_cbr.mp3", "44100_lame_vbr.mp3", "48000_lame_vbr.mp3", "44100_lame_mono.mp3", "44100_ffmpeg.mp3", "44100_untagged.mp3", "tagged.mp3")

    private fun frames(song: ByteArray) = Mp3Frames.open(BytesSource(song))!!

    private fun lengthInFrames(song: ByteArray): Int = generateSequence(0L) { it + 1 }.takeWhile { frames(song).position(it) != null }.count()

    /** Two seconds of sound and what the encoder adds at both ends. */
    @Test
    fun everyFrameOfASongIsFound() {
        for (name in songs) {
            val song = sharedFixture(name)
            val found = frames(song)
            assertEquals(name, 1_152, found.samplesPerFrame)
            if (name[0].isDigit()) assertEquals(name, name.take(5).toInt(), found.sampleRate)
            assertTrue("$name ${lengthInFrames(song)}", lengthInFrames(song) in found.sampleRate * 2 / 1_152 + 1..found.sampleRate * 2 / 1_152 + 3)
        }
    }

    /** The first frame of a LAME file only says how long the song is: decoders do not play it. */
    @Test
    fun theFrameWithTheLengthIsNotCounted() {
        assertTrue(frames(sharedFixture("44100_lame_cbr.mp3")).position(0)!! > 0)
        assertEquals(0L, frames(sharedFixture("44100_untagged.mp3")).position(0))
    }

    @Test
    fun aTagAndDamageInTheMiddleArePassedOver() {
        val song = sharedFixture("44100_lame_vbr.mp3")
        val tag = "ID3".toByteArray() + byteArrayOf(4, 0, 0, 0, 0, 1, 2) + ByteArray(130) { -1 }
        assertEquals(frames(song).position(20)!! + tag.size, frames(tag + song).position(20))
        val at = frames(song).position(30)!!.toInt()
        val broken = song.copyOfRange(0, at) + ByteArray(1_000) { 7 } + song.copyOfRange(at, song.size)
        assertEquals(frames(song).position(40)!! + 1_000, frames(broken).position(40))
    }

    @Test
    fun otherAndDamagedFilesDoNoHarm() {
        for (name in listOf("44100_aac.m4a", "44100.flac", "44100.ogg", "48000.opus", "48000_live.webm")) {
            assertNull(name, Mp3Frames.open(BytesSource(sharedFixture(name))))
        }
        assertNull(Mp3Frames.open(BytesSource(ByteArray(3))))
        for (name in songs) {
            for (bytes in damaged(sharedFixture(name), rounds = 300)) {
                try {
                    Mp3Frames.open(BytesSource(bytes))?.position(50)
                } catch (_: IOException) {
                }
            }
        }
    }
}
