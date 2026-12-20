package com.ruru.rubato.audio

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.PulseLocator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private const val TAG = "AudioEngineSmokeTest"
private const val SR = 44_100
private const val CLICK_FRAME = SR

/**
 * 在模擬器或實機上跑一次真正的解碼器、AudioTrack、時間戳，確認接得起來。
 * 測試音是程式當場合成的（小聲的 440 Hz ＋ 第 1 秒一個脈衝），不用任何外部音檔。
 * 延遲、時間戳精度這類數字要在實機量，這裡只檢查行為。
 */
@RunWith(AndroidJUnit4::class)
class AudioEngineSmokeTest {
    private lateinit var context: Context
    private lateinit var wav: File

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        wav = File(context.cacheDir, "smoke.wav")
        writeWav(wav, frames = 3 * SR) { f ->
            if (f == CLICK_FRAME) 30_000 else (sin(2 * PI * 440 * f / SR) * 2_000).toInt().toShort()
        }
    }

    private fun decode(startUs: Long, endUs: Long): DecodedPcm =
        AudioFileDecoder(context).decode(AudioSource.FilePath(wav.path), startUs, endUs)

    @Test
    fun decodesRequestedRangeCountingFromFileStart() {
        var lastProgress = 0f
        val pcm = AudioFileDecoder(context).decode(
            AudioSource.FilePath(wav.path),
            startUs = 500_000,
            endUs = 2_500_000,
            onProgress = { lastProgress = it },
        )
        Log.i(TAG, "decoder=${pcm.decoderName} rate=${pcm.sampleRate} frames=${pcm.frameCount}")
        assertEquals(SR, pcm.sampleRate)
        assertEquals(SR / 2L, pcm.startFrame)
        assertEquals(2 * SR, pcm.frameCount)
        assertNotNull(pcm.decoderName)
        assertEquals(1f, lastProgress, 0f)
        assertEquals(CLICK_FRAME - SR / 2, PulseLocator.locate(pcm.samples.duplicate(), 2))
    }

    @Test
    fun missingFileIsReportedAsUnavailable() {
        try {
            AudioFileDecoder(context).decode(AudioSource.FilePath(File(context.cacheDir, "nope.mp3").path), 0, 1_000_000)
            throw AssertionError("expected SongUnavailableException")
        } catch (_: SongUnavailableException) {
        }
    }

    @Test
    fun musicClockLocksAdvancesAndPauses() {
        val player = MusicPlayer(decode(0, 3_000_000))
        try {
            player.playFrom(-500_000)
            assertTrue(player.isPlaying)
            waitUntil(2_000) { player.isClockLocked }
            assertTrue(player.hasAudio)
            Log.i(TAG, "locked; routed=${player.routedDevice?.productName} type=${player.routedDevice?.type}")

            var previous = player.songTimeAt(System.nanoTime())
            val t1 = System.nanoTime()
            val s1 = previous
            val until = t1 + 1_000_000_000L
            while (System.nanoTime() < until) {
                val now = player.songTimeAt(System.nanoTime())
                assertTrue("clock went backwards: $previous -> $now", now >= previous - 1_000)
                previous = now
                Thread.sleep(5)
            }
            val t2 = System.nanoTime()
            val s2 = player.songTimeAt(t2)
            val advanced = s2 - s1
            val elapsed = (t2 - t1) / 1_000
            Log.i(TAG, "start=$s1 advanced=${advanced}us over ${elapsed}us clock=${player.clockState}")
            assertTrue("song time near start: $s1", s1 in -500_000..1_000_000)
            assertTrue("advances with real time: $advanced vs $elapsed", abs(advanced - elapsed) < 60_000)

            player.pause()
            assertFalse(player.isPlaying)
            val frozen = player.songTimeAt(System.nanoTime())
            Thread.sleep(200)
            assertEquals(frozen, player.songTimeAt(System.nanoTime()))

            player.playFrom(2_000_000)
            assertEquals(2_000_000, player.songTimeAt(System.nanoTime()))
            waitUntil(2_000) { player.isClockLocked }
            Thread.sleep(300)
            val resumed = player.songTimeAt(System.nanoTime())
            Log.i(TAG, "after resume at 2s: $resumed")
            assertTrue("resumed near 2 s: $resumed", resumed in 2_000_000..2_700_000)
        } finally {
            player.release()
        }
    }

    @Test
    fun hitSoundsMixWithoutErrors() {
        val hits = HitSoundPlayer(context)
        try {
            hits.start()
            Thread.sleep(200)
            repeat(10) {
                hits.hit()
                Thread.sleep(30)
            }
            Thread.sleep(200)
            Log.i(TAG, "hit sounds: rate=${hits.sampleRate} lowLatency=${hits.grantedLowLatency}")
            assertTrue(hits.sampleRate > 0)
        } finally {
            hits.stop()
        }
    }

    @Test
    fun gameAudioWithoutMusicRunsOnSystemClock() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var audio: GameAudio? = null
        instrumentation.runOnMainSync {
            audio = GameAudio(context, pcm = null) { Log.i(TAG, "interrupted: $it") }
        }
        val game = audio!!
        try {
            Log.i(TAG, "output=${game.outputDevice}")
            assertFalse(game.hasMusic)
            var started = false
            instrumentation.runOnMainSync { started = game.playFrom(-1_000_000) }
            assertTrue("audio focus granted", started)
            val t = System.nanoTime()
            Thread.sleep(100)
            val advanced = game.songTimeAt(System.nanoTime()) - game.songTimeAt(t)
            assertTrue(advanced in 90_000..200_000)
            game.hit()
            instrumentation.runOnMainSync { game.onHostPaused() }
            assertFalse("host pause pauses the game", game.isPlaying)
        } finally {
            instrumentation.runOnMainSync { game.release() }
        }
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("timed out after $timeoutMs ms")
            Thread.sleep(5)
        }
    }

    private fun writeWav(file: File, frames: Int, sample: (Int) -> Short) {
        val dataBytes = frames * 4
        val buffer = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
        buffer.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
        buffer.putInt(SR).putInt(SR * 4).putShort(4).putShort(16)
        buffer.put("data".toByteArray()).putInt(dataBytes)
        for (f in 0 until frames) {
            val s = sample(f)
            buffer.putShort(s).putShort(s)
        }
        file.writeBytes(buffer.array())
    }
}
