package com.ruru.rubato.audio

import android.content.res.AssetManager
import android.net.Uri
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.Waveform
import com.ruru.rubato.library.CoverLoader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.random.Random

private const val TAG = "AudioFormatsTest"

/** Decodes the pulse files of the iOS tests with the same expectations: time 0 has to be the same sample in both apps. */
@RunWith(AndroidJUnit4::class)
class AudioFormatsTest {
    @get:Rule val timeout: Timeout = Timeout.seconds(1100)

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val assets: AssetManager = InstrumentationRegistry.getInstrumentation().context.assets
    private val folder = File(context.cacheDir, "formats").apply { mkdirs() }

    private fun bytes(name: String): ByteArray = assets.open(name).use { it.readBytes() }

    private fun file(name: String, content: ByteArray = bytes(name)) = File(folder, name).apply { writeBytes(content) }

    private fun decode(file: File, startUs: Long = 0, endUs: Long = 2_000_000): DecodedPcm =
        AudioFileDecoder(context).decode(AudioSource.FilePath(file.path), startUs, endUs)

    private fun tags(name: String) = SongTags.load(context, AudioSource.FilePath(file(name).path))

    private fun DecodedPcm.level(frame: Int, channel: Int) = abs(samples.get(frame * 2 + channel).toInt())

    private val offsets = mapOf(
        "44100_aac.m4a" to 0, "48000_aac.m4a" to 0, "44100_ffmpeg.m4a" to 0, "44100_alac.m4a" to 0, "44100_adts.aac" to 0,
        "44100_lame_cbr.mp3" to 0, "44100_lame_vbr.mp3" to 0, "48000_lame_vbr.mp3" to 0, "44100_lame_mono.mp3" to 0,
        "44100_ffmpeg.mp3" to 0, "44100_ffmpeg_mono.mp3" to 0, "44100_untagged.mp3" to 576, "44100.flac" to 0, "96000_24.flac" to 0,
        "44100.ogg" to 0, "48000_mono.ogg" to 0, "48000.opus" to 0, "48000_60ms_mono.opus" to 0, "48000_tagged.webm" to 0,
        "48000_video.webm" to 0, "48000_long_video.mp4" to 0, "48000_long_video.webm" to 0, "48000_live.webm" to 0, "44100_vorbis.webm" to 0,
        "48000_he.aac" to 0,
    )

    @Test
    fun songTimeZeroIsTheFirstEncodedSample() {
        val wrong = mutableListOf<String>()
        for ((name, offset) in offsets) {
            val fileRate = name.take(5).toInt()
            val rate = minOf(fileRate, 48_000)
            val pcm = decode(file(name))
            assertEquals(name, rate, pcm.sampleRate)
            assertEquals(name, 0L, pcm.startFrame)
            val found = listOf(0 until rate, rate until rate * 2 - 1_000).map { window -> window.maxBy { pcm.level(it, 0) } }
            val off = listOf(found[0] - rate / 2, found[1] - rate * 3 / 2 - 123 * rate / fileRate)
            Log.i(TAG, "$name pulses=$found offsets=$off expected=$offset frames=${pcm.frameCount} decoder=${pcm.decoderName}")
            if (off.any { abs(it - offset) > 1 }) wrong += "$name $off, expected $offset"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test
    fun surroundIsFoldedIntoStereo() {
        for (name in listOf("48000_surround.flac", "48000_surround.m4a", "48000_surround.ogg", "48000_surround.opus", "48000_surround.webm")) {
            val pcm = decode(file(name))
            fun level(frame: Int, channel: Int) = (-30..30).maxOf { pcm.level(frame + it, channel) }
            val right = level(24_000, 0) to level(24_000, 1)
            val center = level(72_123, 0) to level(72_123, 1)
            Log.i(TAG, "$name right front=$right center=$center")
            assertTrue("$name: the right front channel stays on the right $right", right.second > 10_000 && right.first < right.second / 8)
            assertTrue("$name: the center is on both sides $center", center.first > 5_000 && abs(center.first - center.second) < center.first / 8)
        }
    }

    @Test
    fun anMp3CanGoFromMonoToStereo() {
        val mono = bytes("44100_ffmpeg_mono.mp3")
        val pcm = decode(file("joined.mp3", mono + bytes("44100_ffmpeg.mp3")), endUs = 5_000_000)
        val peaks = listOf(0 until 44_100, 100_000 until 140_000).map { part -> part.maxBy { pcm.level(it, 0) } }
        Log.i(TAG, "joined.mp3 frames=${pcm.frameCount} peaks=$peaks levels=${peaks.map { pcm.level(it, 0) to pcm.level(it, 1) }}")
        assertEquals(22_050, peaks[0])
        assertTrue(peaks.all { pcm.level(it, 0) > 15_000 && pcm.level(it, 1) == pcm.level(it, 0) })
    }

    @Test
    fun aRangeIsTheSamePieceOfTheWholeSong() {
        for (name in listOf("44100_aac.m4a", "44100_adts.aac", "44100_alac.m4a", "44100_lame_vbr.mp3", "44100.ogg", "48000.opus", "48000_video.webm", "96000_24.flac")) {
            val whole = decode(file(name))
            val part = decode(file(name), 400_000, 1_600_000)
            val from = whole.sampleRate * 2 / 5
            assertEquals(name, from.toLong(), part.startFrame)
            assertEquals(name, whole.sampleRate * 6 / 5, part.frameCount)
            assertTrue(name, (0 until part.frameCount * 2).all { part.samples.get(it) == whole.samples.get(from * 2 + it) })
        }
    }

    /** What is wrong with an excerpt, or null. */
    private fun excerptError(name: String, file: File, startUs: Long, endUs: Long): String? {
        val whole = decode(file, endUs = endUs)
        val part = AudioFileDecoder(context).excerpt(AudioSource.FilePath(file.path), startUs, endUs)
        if (part.startFrame != whole.sampleRate * startUs / 1_000_000 || part.endFrame != whole.endFrame) return "$name: ${part.startFrame}..${part.endFrame} of ..${whole.endFrame}"
        val from = part.startFrame.toInt()
        val pulse = (0 until part.frameCount).maxBy { part.level(it, 0) }
        assertTrue("$name: a pulse is in the piece", part.level(pulse, 0) > 2_000)
        val late = pulse + from - (from until whole.frameCount).maxBy { whole.level(it, 0) }
        val off = (0 until part.frameCount * 2).maxOf { abs(part.samples.get(it) - whole.samples.get(from * 2 + it)) }
        return if (off <= 40) null else "$name: $late frames late, samples off by $off"
    }

    /** Listening to the end of a range jumps there: the piece has to be the one the range ends with. */
    @Test
    fun anExcerptIsTheSamePieceOfTheSong() {
        val names = offsets.keys + listOf("48000_surround.opus", "48000_surround.ogg", "48000_surround.flac")
        assertEquals(emptyList<String>(), names.mapNotNull { excerptError(it, file(it), 1_300_000, 1_700_000) })
    }

    /** The table at the start of an MP3 only roughly says where a time is: up to 14 seconds off in half an hour. */
    @Test
    fun anExcerptOfAnMp3IsRightWhereItsTableIsWrong() {
        val song = file("table.mp3", bytes("44100_lame_vbr.mp3") + (1..6).map { bytes("44100_lame_cbr.mp3") }.reduce(ByteArray::plus))
        val whole = decode(song, endUs = 14_000_000)
        val pulseMs = (whole.sampleRate * 10 until whole.sampleRate * 12).maxBy { whole.level(it, 0) } * 1_000L / whole.sampleRate
        assertNull(excerptError("table.mp3", song, (pulseMs - 200) * 1_000, (pulseMs + 200) * 1_000))
    }

    @Test
    fun theWaveformNeedsNoSamples() {
        for (name in listOf("44100_aac.m4a", "44100_alac.m4a", "44100_ffmpeg_mono.mp3", "44100.flac", "96000_24.flac", "44100.ogg", "48000.opus", "48000_video.webm")) {
            val seen = mutableListOf<FloatArray>()
            val progress = mutableListOf<Float>()
            AudioFileDecoder(context).waveform(AudioSource.FilePath(file(name).path), 2_000, 40) { peaks, done ->
                seen += peaks
                progress += done
            }
            assertArrayEquals(name, Waveform.peaks(decode(file(name)), 0, 2_000, 40), seen.last(), 0f)
            assertTrue("$name grows while it is read: ${seen.size}", seen.size > 5)
            assertEquals(name, progress.sorted(), progress)
            assertEquals(name, 1f, progress.last())
        }
    }

    @Test
    fun tagsAreRead() = runBlocking {
        for (name in listOf("tagged.mp3", "tagged.m4a", "tagged.flac", "tagged.ogg", "tagged.opus", "48000_tagged.webm")) {
            val tags = tags(name)
            assertEquals(name, "星軌", tags.title)
            assertEquals(name, "Haruta", tags.artist)
            assertEquals(name, 2_000f, tags.durationMs.toFloat(), 60f)
            if (!name.endsWith(".webm")) assertNotNull(name, CoverLoader.load(context, Uri.fromFile(File(folder, name)).toString()))
        }
    }

    @Test
    fun lengthIsTheLengthOfTheSound() {
        for (name in listOf(
            "48000_live.webm", "48000_video.webm", "48000_long_video.webm", "48000_long_video.mp4", "44100_vorbis.webm", "48000_60ms_mono.opus",
            "48000_mono.ogg", "48000_surround.opus", "44100_alac.m4a", "44100_adts.aac", "48000_he.aac", "96000_24.flac",
        )) {
            val tags = tags(name)
            assertEquals(name, 2_000f, tags.durationMs.toFloat(), 60f)
            assertNull(name, tags.title)
        }
    }

    @Test
    fun aSongCutFromAStreamIsAsLongAsItsSound() {
        for (name in listOf("44100.ogg", "48000.opus")) {
            val song = bytes(name)
            for (page in song.indices.filter { it + 14 <= song.size && String(song, it, 4, Charsets.ISO_8859_1) == "OggS" }) {
                val granule = ByteBuffer.wrap(song).order(ByteOrder.LITTLE_ENDIAN)
                if (granule.getLong(page + 6) > 0) granule.putLong(page + 6, granule.getLong(page + 6) + 480_000)
            }
            val cut = file("cut-$name", song)
            assertEquals(name, 2_000f, SongTags.load(context, AudioSource.FilePath(cut.path)).durationMs.toFloat(), 60f)
        }
    }

    @Test
    fun protectedAndUnsupportedSongsAreToldApart() {
        val song = bytes("44100_aac.m4a")
        val entry = String(song, Charsets.ISO_8859_1).let { it.indexOf("mp4a", it.indexOf("stsd")) }
        for (kind in listOf("drms", "enca")) {
            val locked = file("locked.m4a", song.copyOf().also { kind.toByteArray().copyInto(it, entry) })
            assertThrows<ProtectedAudioException> { decode(locked) }
            assertThrows<ProtectedAudioException> { SongTags.load(context, AudioSource.FilePath(locked.path)) }
        }
        assertThrows<UnsupportedAudioException> { decode(file("48000_ac3.mp4")) }
        assertThrows<UnsupportedAudioException> { tags("48000_ac3.mp4") }
    }

    @Test
    fun aDamagedFileIsADecodeError() {
        assertThrows<AudioDecodeException> { decode(file("broken.mp3", ByteArray(5_000) { 7 })) }
        assertThrows<AudioDecodeException> { decode(file("empty.wav", ByteArray(0))) }
        val rounds = InstrumentationRegistry.getArguments().getString("damageRounds")?.toInt() ?: 6
        val random = Random(20_261_226)
        for (name in offsets.keys) {
            val whole = bytes(name)
            repeat(rounds) { round ->
                val damaged = whole.copyOf()
                repeat(1 + round) { damaged[random.nextInt(if (round % 2 == 0) minOf(1_000, whole.size) else whole.size)] = random.nextInt().toByte() }
                val file = file("damaged-$name", if (round % 3 == 0) damaged.copyOf(1 + random.nextInt(whole.size)) else damaged)
                try {
                    SongTags.load(context, AudioSource.FilePath(file.path))
                } catch (_: IOException) {
                }
                try {
                    decode(file)
                } catch (_: IOException) {
                }
            }
        }
    }

    private inline fun <reified T : Throwable> assertThrows(body: () -> Unit) {
        try {
            body()
        } catch (e: Throwable) {
            assertEquals(T::class.java, e.javaClass)
            return
        }
        throw AssertionError("expected ${T::class.java.simpleName}")
    }
}
