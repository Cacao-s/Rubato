package com.ruru.rubato.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OggTest {
    @Test
    fun aSongStartsWithinItsFirstPage() {
        for (name in listOf("44100.ogg", "48000_mono.ogg", "48000.opus", "tagged.opus")) {
            assertTrue(name, Ogg.firstGranule(BytesSource(sharedFixture(name)))!! in 1..96_000)
        }
    }

    @Test
    fun pagesWithoutSoundAreSkipped() {
        fun page(granule: Long, body: Int) =
            "OggS".toByteArray() + ByteArray(2) + ByteArray(8) { (granule shr 8 * it).toByte() } + ByteArray(12) + byteArrayOf(1, body.toByte()) + ByteArray(body)
        assertEquals(441_000L, Ogg.firstGranule(BytesSource(page(0, 200) + page(-1, 255) + page(441_000, 3))))
        assertNull(Ogg.firstGranule(BytesSource(page(0, 200) + page(-1, 255))))
    }

    @Test
    fun otherFilesHaveNone() {
        for (name in listOf("44100_lame_cbr.mp3", "44100.flac", "48000_live.webm")) assertNull(name, Ogg.firstGranule(BytesSource(sharedFixture(name))))
    }
}
