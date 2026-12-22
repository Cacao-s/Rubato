package com.ruru.rubato.library

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** S2 音樂清單：先用 adb 把 MP3 放進 /sdcard/Music 並掃描、授權 READ_MEDIA_AUDIO，再跑這支 */
@RunWith(AndroidJUnit4::class)
class MediaStoreSongsTest {
    @Test
    fun listsOnlyMp3WithDuration() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("permission must be granted by adb before the test", AudioPermission.isGranted(context))
        val songs = MediaStoreSongs.query(context)
        assertTrue("no song found: push an MP3 to /sdcard/Music and scan it", songs.isNotEmpty())
        assertTrue(songs.all { it.durationMs > 0 && it.uri.startsWith("content://media/") })
        assertTrue(songs.any { it.fileName?.endsWith(".mp3", ignoreCase = true) == true })
        assertTrue(songs.none { it.fileName?.endsWith(".ogg") == true || it.fileName?.endsWith(".wav") == true })
    }
}
