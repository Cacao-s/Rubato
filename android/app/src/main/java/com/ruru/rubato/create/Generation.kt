package com.ruru.rubato.create

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import com.ruru.rubato.R
import com.ruru.rubato.audio.AudioFileDecoder
import com.ruru.rubato.audio.AudioSource
import com.ruru.rubato.audio.SongUnavailableException
import com.ruru.rubato.core.analysis.AnalysisAudio
import com.ruru.rubato.core.analysis.BeatTracker
import com.ruru.rubato.analysis.ml.ModelAnalyzer
import com.ruru.rubato.core.analysis.OnsetBand
import com.ruru.rubato.core.analysis.SignalAnalysis
import com.ruru.rubato.core.analysis.SuperFlux
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.framesToUs
import com.ruru.rubato.core.audio.usToFrames
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.NoteCounts
import com.ruru.rubato.core.generator.AnalysisInput
import com.ruru.rubato.core.generator.ChartGenerator
import com.ruru.rubato.core.geometry.JudgeLine
import com.ruru.rubato.db.SongKind
import com.ruru.rubato.play.PlayableSong
import com.ruru.rubato.prototype.Measurements
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

/** S2 選到的歌（[source] 也可以是 App 內建的示範歌曲，F7） */
data class SongInfo(
    val source: AudioSource,
    /** 歌名：MP3 標籤，沒有就用檔名（不含副檔名），都沒有是 null，畫面顯示時再換成翻譯過的 `common_untitled`（data-model `game`） */
    val title: String?,
    val artist: String?,
    val durationMs: Long,
    /** 沒有路徑的檔名（`song_file_name`，歌名讀不到時顯示） */
    val fileName: String? = null,
    /** MP3 標籤裡的歌名；沒有標籤是 null（比對歌對不上時只比有標籤的，D-70） */
    val tagTitle: String? = null,
    /** `song_source`：`media_store`（音樂清單）或 `document`（檔案挑選器）（data-model `game`） */
    val sourceKind: String = SongKind.DOCUMENT,
)

/** 選到的檔案不是 MP3（F1：Phase 1 只支援 MP3） */
class NotMp3Exception : Exception("not an MP3")

object SongInfoLoader {
    private val MP3_TYPES = setOf("audio/mpeg", "audio/mp3", "audio/mpeg3", "audio/x-mpeg-3")

    /** 讀歌名、歌手、長度。會碰檔案，在背景執行緒呼叫 */
    fun load(context: Context, uri: Uri, sourceKind: String = SongKind.DOCUMENT): SongInfo {
        val resolver = context.contentResolver
        val name = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (e: RuntimeException) {
            null
        }
        val type = resolver.getType(uri)
        if (type !in MP3_TYPES && name?.endsWith(".mp3", ignoreCase = true) != true) throw NotMp3Exception()

        var title: String? = null
        var artist: String? = null
        var duration: Long? = null
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        } catch (e: RuntimeException) {
            throw SongUnavailableException("cannot read $uri", e)
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
        if (duration == null || duration <= 0) duration = durationFromExtractor(context, uri)
        if (duration == null || duration <= 0) throw SongUnavailableException("no duration: $uri")
        return SongInfo(
            source = AudioSource.ContentUri(uri),
            title = title?.takeIf { it.isNotBlank() } ?: name?.substringBeforeLast('.'),
            artist = artist?.takeIf { it.isNotBlank() },
            durationMs = duration,
            fileName = name,
            tagTitle = title?.takeIf { it.isNotBlank() },
            sourceKind = sourceKind,
        )
    }

    private fun durationFromExtractor(context: Context, uri: Uri): Long? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
                .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?.takeIf { it.containsKey(MediaFormat.KEY_DURATION) }
                ?.getLong(MediaFormat.KEY_DURATION)?.div(1000)
        } catch (_: Exception) {
            null
        } finally {
            extractor.release()
        }
    }
}

/** S4 的四個階段（D-50：讀取歌曲、聽節拍、抓旋律、排節奏點，文字是玩家看得懂的說法） */
enum class GenerationStage(@StringRes val labelRes: Int, val weight: Float) {
    DECODE(R.string.s4_stage_decode, 0.35f),
    BEATS(R.string.s4_stage_beats, 0.2f),
    MELODY(R.string.s4_stage_melody, 0.4f),
    NOTES(R.string.s4_stage_notes, 0.05f),
}

/** 產生完的結果，[song] 不帶音樂；[modelProblems] 是 AI 模型沒跑成的原因（規則改用退路） */
class Generated(
    val song: PlayableSong,
    val counts: NoteCounts,
    val decodeMs: Long,
    val analysisMs: Long,
    val modelMs: Long,
    val generateMs: Long,
    val modelProblems: List<String>,
)

/**
 * S4 產生（D-50：App 內的 coroutine，有進度、可以取消）：
 * 解碼 → 訊號處理（重取樣、SuperFlux、節拍）→ AI 模型（Basic Pitch、YAMNet）→ 規則（`ChartGenerator`）。
 * - 分析範圍前後各多留 [ANALYSIS_PAD_MS]（規則要範圍前後各 4 拍，D-41）。
 * - 解碼範圍再多留前導（最多兩趟 ＋ 1 秒）和結尾淡出，遊玩時不用再解一次（原型簡化；正式版每次開始玩都解碼，D-62）。
 * - 每一步的時間記到 [Measurements]。
 */
class GenerationPipeline(private val context: Context) {
    suspend fun run(
        song: SongInfo,
        startMs: Long,
        endMs: Long,
        onProgress: (GenerationStage, Float) -> Unit,
    ): Generated = withContext(Dispatchers.Default) {
        val job = coroutineContext.job
        val isCancelled = { !job.isActive }
        onProgress(GenerationStage.DECODE, 0f)
        val decodeStartMs = maxOf(0L, startMs - DECODE_LEAD_MS)
        val decodeEndMs = endMs + maxOf(ANALYSIS_PAD_MS, DECODE_TAIL_MS)
        val t0 = System.nanoTime()
        val pcm = AudioFileDecoder(context).decode(
            source = song.source,
            startUs = decodeStartMs * 1000,
            endUs = decodeEndMs * 1000,
            onProgress = { onProgress(GenerationStage.DECODE, it) },
            isCancelled = isCancelled,
        )
        val decodeMs = (System.nanoTime() - t0) / 1_000_000
        Measurements.record(
            Measurements.Decode(song.title.orEmpty(), decodeMs, pcm.frameCount.toDouble() / pcm.sampleRate, pcm.sampleRate, pcm.decoderName),
        )
        coroutineContext.ensureActive()

        // 分析這一段：範圍前後各多留一點，時間 0 是 audioStartMs
        val rate = pcm.sampleRate
        val from = (usToFrames((startMs - ANALYSIS_PAD_MS).coerceAtLeast(0) * 1000, rate) - pcm.startFrame)
            .coerceIn(0L, pcm.frameCount.toLong()).toInt()
        val to = (usToFrames((endMs + ANALYSIS_PAD_MS) * 1000, rate) - pcm.startFrame)
            .coerceIn(from.toLong(), pcm.frameCount.toLong()).toInt()
        val audioStartMs = framesToUs(pcm.startFrame + from, rate) / 1000
        val slice = pcm.samples.duplicate()
        slice.limit(to * DecodedPcm.CHANNELS)
        slice.position(from * DecodedPcm.CHANNELS)

        onProgress(GenerationStage.BEATS, 0f)
        val t1 = System.nanoTime()
        val audio = AnalysisAudio.fromPcm16(slice, DecodedPcm.CHANNELS, rate)
        val t2 = System.nanoTime()
        coroutineContext.ensureActive()
        onProgress(GenerationStage.BEATS, 0.2f)
        val onsets = SuperFlux().analyze(audio)
        val t3 = System.nanoTime()
        coroutineContext.ensureActive()
        onProgress(GenerationStage.BEATS, 0.8f)
        val beats = BeatTracker().track(onsets)
        val t4 = System.nanoTime()
        coroutineContext.ensureActive()
        val analysis = Measurements.Analysis(
            audioSeconds = audio.size.toDouble() / AnalysisAudio.SAMPLE_RATE,
            resampleMs = (t2 - t1) / 1_000_000,
            onsetMs = (t3 - t2) / 1_000_000,
            beatMs = (t4 - t3) / 1_000_000,
            bpm = beats.bpm,
            beats = beats.beatTimesSec.size,
            onsets = onsets.onsets(OnsetBand.FULL).size,
        )
        Measurements.record(analysis)

        onProgress(GenerationStage.MELODY, 0f)
        val model = ModelAnalyzer(context).analyze(audio, { onProgress(GenerationStage.MELODY, it) }, isCancelled)
        val t5 = System.nanoTime()
        Measurements.record(
            Measurements.Model(
                audioSeconds = analysis.audioSeconds,
                totalMs = (t5 - t4) / 1_000_000,
                timing = model.timing,
                notes = model.notes.size,
                voiceSegments = model.voice.size,
                problems = model.problems,
            ),
        )
        coroutineContext.ensureActive()

        onProgress(GenerationStage.NOTES, 0f)
        val signal = SignalAnalysis(audio, onsets, beats)
        val generated = ChartGenerator.generate(AnalysisInput.of(signal, model.notes, model.voice, audioStartMs), startMs, endMs)
        val chart = generated.chart
        val t6 = System.nanoTime()
        val playable = chart.playableNotes(startMs, endMs)
        Measurements.record(
            Measurements.Generate(
                ms = (t6 - t5) / 1_000_000,
                notes = playable.size,
                candidates = chart.notes.count { !it.enabled },
                difficulty = generated.difficulty,
                beatsPerPass = JudgeLine.chooseBeatsPerPass(chart.timing.bpm),
                sweepMs = chart.sweep.periodMs,
            ),
        )
        onProgress(GenerationStage.NOTES, 1f)
        Generated(
            song = PlayableSong(song.title ?: context.getString(R.string.common_untitled), song.artist, null, chart, startMs, endMs, generated.difficulty),
            counts = ChartStats.counts(playable),
            decodeMs = decodeMs,
            analysisMs = analysis.totalMs,
            modelMs = (t5 - t4) / 1_000_000,
            generateMs = (t6 - t5) / 1_000_000,
            modelProblems = model.problems,
        )
    }

    companion object {
        /** 前導最長：兩趟（一趟最多約 3 秒）＋ 1 秒，再多留一點 */
        const val DECODE_LEAD_MS = 8_000L

        /** 範圍結束後淡出 1 秒，多留一點 */
        const val DECODE_TAIL_MS = 1_500L

        /** 規則要範圍前後各 4 拍（D-41）：慢歌 60 BPM 的 4 拍 */
        const val ANALYSIS_PAD_MS = 4_000L
    }
}
