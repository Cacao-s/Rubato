package com.ruru.rubato.analysis.ml

import android.content.res.AssetManager
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.core.analysis.AnalysisAudio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

private const val TAG = "ModelSmokeTest"
private const val SR = AnalysisAudio.SAMPLE_RATE

/**
 * 在模擬器或實機上真的載入 LiteRT 和兩個模型跑一次。測試音是程式當場合成的，不用外部音檔。
 * 推論時間只在 Logcat 記下來當參考（模擬器和實機差很多），不當門檻。
 */
@RunWith(AndroidJUnit4::class)
class ModelAnalyzerSmokeTest {
    private lateinit var assets: AssetManager

    @Before
    fun setUp() {
        assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
    }

    private fun sine(buf: FloatArray, freq: Double, startSec: Double, durSec: Double, amp: Double = 0.5) {
        val start = (startSec * SR).toInt()
        val len = (durSec * SR).toInt()
        val fade = (0.01 * SR).toInt()
        for (i in 0 until len) {
            val idx = start + i
            if (idx !in buf.indices) break
            val env = minOf(1.0, i.toDouble() / fade, (len - i).toDouble() / fade)
            buf[idx] += (amp * env * sin(2 * PI * freq * i / SR)).toFloat()
        }
    }

    /** A4（440 Hz）從 0.25 秒開始響 1 秒：Basic Pitch 抓到 MIDI 69 附近、時間對得上。 */
    @Test
    fun basicPitchFindsA4() {
        val audio = FloatArray(2 * SR)
        sine(audio, 440.0, startSec = 0.25, durSec = 1.0)
        val result = ModelAnalyzer(assets).analyze(audio)
        Log.i(TAG, "A4 notes=${result.notes} voice=${result.voice} problems=${result.problems} ${result.timing}")
        assertTrue(result.problems.toString(), result.problems.isEmpty())

        val a4 = result.notes.filter { abs(it.midi - 69) <= 1 }
        assertTrue("no note near MIDI 69: ${result.notes}", a4.isNotEmpty())
        val longest = a4.maxBy { it.endMs - it.startMs }
        assertEquals(69, longest.midi)
        assertEquals(250.0, longest.startMs.toDouble(), 60.0)
        assertEquals(1_250.0, longest.endMs.toDouble(), 120.0)

        // 人聲段落蓋滿整段聲音；純正弦不算唱歌
        assertEquals(0, result.voice.first().startMs)
        assertEquals(2_000, result.voice.last().endMs)
        assertTrue(result.voice.none { it.vocal })
    }

    /** 90 秒的合成旋律：量推論要多久（只記錄），順便確認結果都有出來。 */
    @Test
    fun ninetySecondsTiming() {
        val audio = melody(90.0, seed = 3)
        val progress = ArrayList<Float>()
        val start = System.nanoTime()
        val result = ModelAnalyzer(assets).analyze(audio, onProgress = { progress += it })
        val totalMs = (System.nanoTime() - start) / 1_000_000
        Log.i(
            TAG,
            "90s total=${totalMs}ms threads=${LiteRtModel.cpuThreads()} cores=${Runtime.getRuntime().availableProcessors()} " +
                "${result.timing} notes=${result.notes.size} voice=${result.voice}",
        )
        assertTrue(result.problems.toString(), result.problems.isEmpty())
        assertEquals(55, result.timing.basicPitchWindows)
        assertTrue(result.notes.size > 50)
        assertEquals(90_000, result.voice.last().endMs)
        assertEquals(1f, progress.last(), 0f)
        assertTrue("progress must not go back", progress.zipWithNext().all { (a, b) -> b >= a })
    }

    /** 同一段跑兩次，音符和人聲段落完全一樣（LiteRT 多執行緒，研究〈背景執行與進度〉）。 */
    @Test
    fun sameInputSameResult() {
        val audio = melody(12.0, seed = 5)
        val first = ModelAnalyzer(assets).analyze(audio)
        val second = ModelAnalyzer(assets).analyze(audio)
        assertTrue(first.notes.isNotEmpty())
        assertEquals(first.notes, second.notes)
        assertEquals(first.voice, second.voice)
    }

    /** 模型檔不在：兩邊都回空清單、記下原因，不丟例外。 */
    @Test
    fun missingModelsGiveEmptyResults() {
        val analyzer = ModelAnalyzer(assets, basicPitchAsset = "models/missing.tflite", yamnetAsset = "models/missing2.tflite")
        val result = analyzer.analyze(melody(3.0, seed = 1))
        Log.i(TAG, "missing models problems=${result.problems}")
        assertTrue(result.notes.isEmpty())
        assertTrue(result.voice.isEmpty())
        assertEquals(2, result.problems.size)
    }

    /** 取消：下一段推論前就停，丟 CancellationException。 */
    @Test
    fun cancelStopsBeforeNextWindow() {
        var calls = 0
        var cancelled = false
        try {
            ModelAnalyzer(assets).analyze(
                melody(30.0, seed = 2),
                onProgress = { calls++ },
                isCancelled = { calls >= 3 },
            )
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals(3, calls)
    }

    /** 一個音接一個音的旋律（MIDI 55～76，每個 0.2～0.6 秒）加一點噪音。 */
    private fun melody(sec: Double, seed: Int): FloatArray {
        val r = Random(seed)
        val audio = FloatArray((sec * SR).toInt()) { (r.nextFloat() * 2f - 1f) * 0.005f }
        var t = 0.2
        while (t < sec - 0.7) {
            val midi = 55 + r.nextInt(22)
            val dur = 0.2 + r.nextDouble() * 0.4
            sine(audio, 440.0 * Math.pow(2.0, (midi - 69) / 12.0), t, dur, amp = 0.4)
            t += dur + 0.05
        }
        return audio
    }
}
