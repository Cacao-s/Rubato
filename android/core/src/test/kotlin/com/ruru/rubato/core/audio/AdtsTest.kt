package com.ruru.rubato.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdtsTest {
    private val song = sharedFixture("44100_adts.aac")

    @Test
    fun rateComesFromTheFirstHeader() {
        assertEquals(44_100, Adts.sampleRate(BytesSource(song)))
        assertEquals(24_000, Adts.sampleRate(BytesSource(byteArrayOf(-1, -15, 0x58) + ByteArray(20))))
    }

    @Test
    fun aTagBeforeTheSongIsSkipped() {
        val tag = "ID3".toByteArray() + byteArrayOf(4, 0, 0, 0, 0, 1, 2) + ByteArray(130)
        assertEquals(44_100, Adts.sampleRate(BytesSource(tag + song)))
    }

    @Test
    fun otherFilesAreNotAdts() {
        for (name in listOf("44100_untagged.mp3", "44100_lame_cbr.mp3", "tagged.mp3", "44100_aac.m4a", "44100.flac", "44100.ogg", "48000_live.webm")) {
            assertNull(name, Adts.sampleRate(BytesSource(sharedFixture(name))))
        }
        assertNull(Adts.sampleRate(BytesSource(ByteArray(3))))
        assertNull(Adts.sampleRate(BytesSource("ID3".toByteArray() + byteArrayOf(4, 0, 0, 0x7F, 0x7F, 0x7F, 0x7F))))
    }
}
