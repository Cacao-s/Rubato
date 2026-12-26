package com.ruru.rubato.core.audio

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Mp4TrackTest {
    private fun open(bytes: ByteArray) = Mp4Track.open(BytesSource(bytes))

    private fun renamed(from: String, to: String): ByteArray {
        val bytes = sharedFixture("44100_aac.m4a")
        val at = String(bytes, Charsets.ISO_8859_1).let { it.indexOf(from, it.indexOf("stsd")) }
        to.toByteArray().copyInto(bytes, at)
        return bytes
    }

    @Test
    fun lengthIsThatOfTheSoundNotOfThePicture() {
        assertEquals(2_000L, open(sharedFixture("48000_long_video.mp4"))!!.durationMs)
    }

    @Test
    fun lengthFollowsTheEditList() {
        assertEquals(2_000L, open(sharedFixture("44100_ffmpeg.m4a"))!!.durationMs)
        assertEquals(2_000L, open(sharedFixture("44100_alac.m4a"))!!.durationMs)
    }

    @Test
    fun protectedSongsAreRecognized() {
        assertTrue(open(renamed("mp4a", "drms"))!!.isProtected)
        assertTrue(open(renamed("mp4a", "enca"))!!.isProtected)
        assertFalse(open(sharedFixture("44100_aac.m4a"))!!.isProtected)
    }

    @Test
    fun aVideoWithoutSoundHasNoTrack() {
        val silent = sharedFixture("48000_long_video.mp4")
        val at = String(silent, Charsets.ISO_8859_1).indexOf("soun")
        "none".toByteArray().copyInto(silent, at)
        assertNull(open(silent))
    }

    @Test(timeout = 60_000)
    fun boxesInsideBoxesDoNotOverflowTheStack() {
        val depth = 100_000
        val bytes = java.nio.ByteBuffer.allocate(depth * 8)
        for (i in 0 until depth) bytes.putInt((depth - i) * 8).put((if (i == 0) "moov" else if (i == 1) "trak" else "mdia").toByteArray())
        assertNull(open(bytes.array()))
    }

    @Test(timeout = 60_000)
    fun damagedHeadersOnlyThrowIOExceptions() {
        for (file in listOf("48000_long_video.mp4", "tagged.m4a")) {
            for (bytes in damaged(sharedFixture(file), 2_000)) {
                try {
                    open(bytes)
                } catch (_: IOException) {
                }
            }
        }
    }
}
