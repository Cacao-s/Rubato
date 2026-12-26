package com.ruru.rubato.create

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.R
import com.ruru.rubato.audio.AudioSource
import com.ruru.rubato.ui.UiText
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The waveform and the listen buttons of S3 and S31, on real files */
@RunWith(AndroidJUnit4::class)
class SongPreviewTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "song-preview-test")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var soundAllowed = true
    private val preview = SongPreview(context, scope) { soundAllowed }

    @Before
    fun setUp() {
        folder.mkdirs()
    }

    @After
    fun tearDown() {
        onMain { preview.release() }
        scope.cancel()
        folder.deleteRecursively()
    }

    private fun <T> onMain(body: () -> T): T {
        var result: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { result = runCatching(body) }
        return result!!.getOrThrow()
    }

    private fun waitUntil(what: String, timeoutMs: Long = 20_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (!onMain(condition)) {
            assertTrue("timed out: $what", System.nanoTime() < deadline)
            Thread.sleep(5)
        }
    }

    private fun wav(seconds: Int): AudioSource {
        val rate = 8_000
        val second = ByteBuffer.allocate(rate * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until rate) second.putShort((sin(2 * PI * 220 * i / rate) * 16_000).toInt().toShort())
        val size = rate * 2 * seconds
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(size)
        val file = File(folder, "$seconds.wav")
        file.outputStream().buffered().use { out ->
            out.write(header.array())
            repeat(seconds) { out.write(second.array()) }
        }
        return AudioSource.FilePath(file.path)
    }

    /** Songs over ten minutes had neither: the whole song had to be in memory first */
    @Test
    fun aLongSongHasAWaveformAndCanBeListenedTo() {
        onMain { preview.read(wav(1_800), 1_800_000) }
        assertTrue("no need to wait for the waveform", onMain { preview.canPreview })
        waitUntil("the beginning of the waveform") { preview.waveform != null }
        assertTrue("fills up from the left", onMain { preview.progress != null && preview.waveform!!.last() == 0f && preview.waveform!!.first() > 0.3f })
        waitUntil("all of it") { preview.progress == null }
        assertTrue(onMain { !preview.unreadable && preview.waveform!!.all { it > 0.3f } })

        onMain { preview.toggle(RangePreview.END, 1_600_000, 1_700_000) }
        assertEquals(RangePreview.END, onMain { preview.previewing })
        val heard = measureTimeMillis { waitUntil("the end of the range") { preview.previewing == null } }
        assertTrue("$heard ms", heard in SongPreview.PREVIEW_END_MS - 300..SongPreview.PREVIEW_END_MS + 3_000)
        assertNull(onMain { preview.notice })

        onMain { preview.toggle(RangePreview.START, 1_600_000, 1_700_000) }
        onMain { preview.toggle(RangePreview.START, 1_600_000, 1_700_000) }
        assertNull("the same button stops it", onMain { preview.previewing })
    }

    @Test
    fun listeningDuringACallSaysWhyAndPlaysNothing() {
        onMain { preview.read(wav(20), 20_000) }
        soundAllowed = false
        onMain { preview.toggle(RangePreview.START, 0, 20_000) }
        waitUntil("refused") { preview.previewing == null }
        assertEquals(UiText(R.string.s5_call_notice), onMain { preview.notice })

        soundAllowed = true
        onMain { preview.toggle(RangePreview.START, 0, 20_000) }
        assertNull(onMain { preview.notice })
        assertEquals(RangePreview.START, onMain { preview.previewing })
    }

    @Test
    fun aSongThatCannotBeReadSaysSo() {
        val broken = File(folder, "broken.mp3").apply { writeBytes(ByteArray(50_000) { 7 }) }
        onMain { preview.read(AudioSource.FilePath(broken.path), 60_000) }
        waitUntil("no waveform") { preview.unreadable }
        waitUntil("done") { preview.progress == null }
        assertNull(onMain { preview.waveform })
        onMain { preview.toggle(RangePreview.START, 0, 20_000) }
        waitUntil("explained") { preview.notice != null }
        assertEquals(UiText(R.string.s1_msg_unreadable), onMain { preview.notice })
        assertNull(onMain { preview.previewing })
    }
}
