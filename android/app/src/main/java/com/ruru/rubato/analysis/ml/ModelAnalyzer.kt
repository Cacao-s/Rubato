package com.ruru.rubato.analysis.ml

import android.content.Context
import android.content.res.AssetManager
import android.os.SystemClock
import android.util.Log
import com.ruru.rubato.core.analysis.AnalysisAudio
import com.ruru.rubato.core.analysis.pitch.BasicPitchNotes
import com.ruru.rubato.core.analysis.pitch.BasicPitchParams
import com.ruru.rubato.core.analysis.pitch.PitchNote
import com.ruru.rubato.core.analysis.voice.VoiceSegment
import com.ruru.rubato.core.analysis.voice.VoiceSmoother
import com.ruru.rubato.core.analysis.voice.VoiceSmoothing
import com.ruru.rubato.core.analysis.voice.YamnetVoice
import com.ruru.rubato.core.audio.DecodedPcm
import kotlin.coroutines.cancellation.CancellationException

/**
 * AI 模型的分析結果。時間都從分析用 PCM 的第 0 個樣本算起（毫秒）；換成歌的時間要加 `DecodedPcm.startUs`。
 *
 * @property notes Basic Pitch 抓到的音符（人聲音域 MIDI 40～84），依開始時間、音高排序；失敗時是空的。
 * @property voice 有沒有人聲的段落，從 0 到整段結束、首尾相接；失敗時是空的。
 * @property problems 失敗的原因（模型載入、推論）；空的代表兩個模型都跑完。
 */
class ModelAnalysis(
    val notes: List<PitchNote>,
    val voice: List<VoiceSegment>,
    val problems: List<String>,
    val timing: ModelTiming,
)

/** 各步驟花的時間（毫秒），給量測畫面看。 */
data class ModelTiming(
    val basicPitchMs: Long,
    val postProcessMs: Long,
    val yamnetMs: Long,
    val basicPitchWindows: Int,
    val yamnetWindows: Int,
)

/**
 * AI 模型這段的入口（D-42、D-43、D-56）：同一份分析用聲音先跑 Basic Pitch（音符），再跑 YAMNet（人聲段落）。
 * - 一次只開一個模型，跑完就釋放（研究〈記憶體〉）。
 * - 模型載入或推論失敗時，那一邊回傳空清單、原因記在 [ModelAnalysis.problems] 和 Logcat，不丟例外；規則那邊用退路。
 * - 會花幾秒，在背景執行緒呼叫；[onProgress]（0～1）在同一個執行緒回報。
 *   [isCancelled] 每段推論前檢查一次，回 true 就丟 [CancellationException]（協程裡傳 `{ !isActive }`）。
 */
class ModelAnalyzer(
    private val assets: AssetManager,
    private val threads: Int = LiteRtModel.cpuThreads(),
    private val pitchParams: BasicPitchParams = BasicPitchParams(),
    private val voiceSmoothing: VoiceSmoothing = VoiceSmoothing(),
    private val basicPitchAsset: String = BasicPitchRunner.ASSET,
    private val yamnetAsset: String = YamnetRunner.ASSET,
) {
    constructor(context: Context) : this(context.assets)

    /** 解碼好的一段歌：先轉成分析用的單聲道 22,050 Hz（D-38）。已經有 `SignalAnalysis.audio` 的話用另一個多載，省一次轉換。 */
    fun analyze(
        pcm: DecodedPcm,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): ModelAnalysis = analyze(
        AnalysisAudio.fromPcm16(pcm.samples, DecodedPcm.CHANNELS, pcm.sampleRate),
        onProgress,
        isCancelled,
    )

    /** [audio] 是分析用的聲音：單聲道 22,050 Hz、−1～1（`AnalysisAudio`、`SignalAnalysis.audio`）。 */
    fun analyze(
        audio: FloatArray,
        onProgress: (Float) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): ModelAnalysis {
        val problems = ArrayList<String>()
        val durationMs = (audio.size * 1000L / AnalysisAudio.SAMPLE_RATE).toInt()
        val checkCancelled = { if (isCancelled()) throw CancellationException("model analysis cancelled") }
        onProgress(0f)

        var windows = 0
        var t0 = SystemClock.elapsedRealtime()
        val activations = attempt("Basic Pitch", problems) {
            BasicPitchRunner.load(assets, basicPitchAsset, threads).use { runner ->
                runner.run(audio) { done, total ->
                    windows = total
                    onProgress(PITCH_END * done / total)
                    checkCancelled()
                }
            }
        }
        val basicPitchMs = SystemClock.elapsedRealtime() - t0

        t0 = SystemClock.elapsedRealtime()
        val notes = activations?.let {
            attempt("Basic Pitch post-processing", problems) { BasicPitchNotes.toNotes(it, pitchParams) }
        }.orEmpty()
        val postProcessMs = SystemClock.elapsedRealtime() - t0
        onProgress(POST_END)
        checkCancelled()

        var yamnetWindows = 0
        t0 = SystemClock.elapsedRealtime()
        val voice = attempt("YAMNet", problems) {
            val audio16k = YamnetVoice.resample(audio)
            onProgress(RESAMPLE_END)
            checkCancelled()
            val scores = YamnetRunner.load(assets, yamnetAsset, threads).use { runner ->
                runner.run(audio16k) { done, total ->
                    yamnetWindows = total
                    onProgress(RESAMPLE_END + (1f - RESAMPLE_END) * done / total)
                    checkCancelled()
                }
            }
            val hopMs = YamnetVoice.WINDOW_SAMPLES * 1000.0 / YamnetVoice.SAMPLE_RATE
            VoiceSmoother.segments(scores, hopMs, durationMs, voiceSmoothing)
        }.orEmpty()
        val yamnetMs = SystemClock.elapsedRealtime() - t0
        onProgress(1f)

        val timing = ModelTiming(basicPitchMs, postProcessMs, yamnetMs, windows, yamnetWindows)
        Log.i(TAG, "notes=${notes.size} voice=${voice.size} problems=${problems.size} $timing")
        return ModelAnalysis(notes, voice, problems, timing)
    }

    /** 失敗時記下原因、回 null；取消照樣往外丟。記憶體不夠也當失敗（便宜手機，研究〈記憶體〉）。 */
    private inline fun <T> attempt(what: String, problems: MutableList<String>, block: () -> T): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(what, e, problems)
        } catch (e: LinkageError) {
            fail(what, e, problems)
        } catch (e: OutOfMemoryError) {
            fail(what, e, problems)
        }

    private fun fail(what: String, e: Throwable, problems: MutableList<String>): Nothing? {
        val reason = "$what failed: ${e.javaClass.simpleName}: ${e.message}"
        Log.w(TAG, reason, e)
        problems += reason
        return null
    }

    private companion object {
        const val TAG = "ModelAnalyzer"

        // 進度的比例照模擬器量的 90 秒：Basic Pitch 推論 2.3 秒、後處理 0.1 秒、YAMNet（含重取樣）0.3 秒；實機量了再調
        const val PITCH_END = 0.82f
        const val POST_END = 0.86f
        const val RESAMPLE_END = 0.88f
    }
}
