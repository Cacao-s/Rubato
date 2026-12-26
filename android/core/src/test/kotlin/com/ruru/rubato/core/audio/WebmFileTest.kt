package com.ruru.rubato.core.audio

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebmFileTest {
    private fun open(name: String) = WebmFile.open(BytesSource(sharedFixture(name)))

    @Test
    fun tagsAreRead() {
        val file = open("48000_tagged.webm")
        assertEquals("星軌", file.title)
        assertEquals("Haruta", file.artist)
        assertNull(open("48000_live.webm").title)
    }

    @Test
    fun lengthIsKnownWithoutAHeaderAndWithALongerPicture() {
        for (file in listOf("48000_live.webm", "48000_video.webm", "48000_long_video.webm", "44100_vorbis.webm", "48000_tagged.webm")) {
            assertEquals(file, 2_000.0, open(file).durationMs.toDouble(), 60.0)
        }
    }

    @Test(timeout = 60_000)
    fun damagedFilesOnlyThrowIOExceptions() {
        for (file in listOf("48000_live.webm", "48000_tagged.webm", "48000_long_video.webm")) {
            for (bytes in damaged(sharedFixture(file), 2_000)) {
                try {
                    WebmFile.open(BytesSource(bytes))
                } catch (_: IOException) {
                }
            }
        }
    }
}
