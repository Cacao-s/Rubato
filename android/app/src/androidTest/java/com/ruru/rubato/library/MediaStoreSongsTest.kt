package com.ruru.rubato.library

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** S2 音樂清單：先用 adb 把 MP3、M4A、WAV、FLAC、Ogg、Opus、AAC、M4P、WMA 各一首放進 /sdcard/Music 並掃描、授權 READ_MEDIA_AUDIO，再跑這支 */
@RunWith(AndroidJUnit4::class)
class MediaStoreSongsTest {
    @Test
    fun listsEveryPlayableFormat() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("permission must be granted by adb before the test", AudioPermission.isGranted(context))
        val songs = MediaStoreSongs.query(context)
        assertTrue("no song found: push the files to /sdcard/Music and scan them", songs.isNotEmpty())
        assertTrue(songs.all { it.durationMs > 0 && it.uri.startsWith("content://media/") })
        val extensions = songs.map { it.fileName!!.substringAfterLast('.').lowercase() }.toSet()
        assertEquals(emptySet<String>(), setOf("mp3", "m4a", "wav", "flac", "ogg", "opus", "aac") - extensions)
        assertEquals(emptySet<String>(), extensions intersect setOf("m4p", "wma"))
    }
}
