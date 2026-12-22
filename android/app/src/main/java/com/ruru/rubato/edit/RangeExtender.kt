package com.ruru.rubato.edit

import android.content.Context
import android.net.Uri
import com.ruru.rubato.analysis.ml.ModelAnalyzer
import com.ruru.rubato.audio.AudioFileDecoder
import com.ruru.rubato.audio.AudioSource
import com.ruru.rubato.core.analysis.AnalysisAudio
import com.ruru.rubato.core.analysis.SignalAnalyzer
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.generator.AnalysisInput
import com.ruru.rubato.core.generator.ChartGenerator
import com.ruru.rubato.core.generator.TimeSpan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

/**
 * S31 放寬到沒產生過的地方：只分析新的那段（解碼、訊號處理、AI 模型），再交給 `ChartGenerator.extend` 接上去（WD-31）。
 * - 每段前後各多留 [PAD_MS]（規則要前後各 4 拍，D-41）。
 * - 左右都放寬時有兩段，一段一段接；你改過的點、手動加的點一個都不動。
 * - 在背景執行，取消就丟 `CancellationException`，範圍不變。
 */
class RangeExtender(private val context: Context) {
    /** [onProgress] 第幾段（從 0）、一共幾段、這一段的進度 0～1 */
    suspend fun extend(
        chart: Chart,
        songUri: Uri,
        missing: List<TimeSpan>,
        newRangeStartMs: Long,
        newRangeEndMs: Long,
        onProgress: (segment: Int, total: Int, fraction: Float) -> Unit,
    ): Chart = withContext(Dispatchers.Default) {
        val job = coroutineContext.job
        var current = chart
        missing.forEachIndexed { index, span ->
            val report = { fraction: Float -> onProgress(index, missing.size, fraction) }
            report(0f)
            val decodeStart = maxOf(0L, span.startMs - PAD_MS)
            val pcm = AudioFileDecoder(context).decode(
                source = AudioSource.ContentUri(songUri),
                startUs = decodeStart * 1000,
                endUs = (span.endMs + PAD_MS) * 1000,
                onProgress = { report(it * DECODE_SHARE) },
                isCancelled = { !job.isActive },
            )
            ensureActive()
            val audio = AnalysisAudio.fromPcm16(pcm.samples.duplicate(), DecodedPcm.CHANNELS, pcm.sampleRate)
            val signal = SignalAnalyzer().analyze(audio)
            report(DECODE_SHARE + SIGNAL_SHARE)
            ensureActive()
            val model = ModelAnalyzer(context).analyze(
                audio,
                { report(DECODE_SHARE + SIGNAL_SHARE + it * MODEL_SHARE) },
                { !job.isActive },
            )
            ensureActive()
            val input = AnalysisInput.of(signal, model.notes, model.voice, pcm.startUs / 1000)
            current = ChartGenerator.extend(current, span, input, newRangeStartMs, newRangeEndMs).chart
            report(1f)
        }
        current
    }

    companion object {
        /** 規則要新段前後各 4 拍（D-41）：慢歌 60 BPM 的 4 拍 */
        const val PAD_MS = 4_000L
        private const val DECODE_SHARE = 0.35f
        private const val SIGNAL_SHARE = 0.2f
        private const val MODEL_SHARE = 0.4f
    }
}
