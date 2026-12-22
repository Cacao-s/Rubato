package com.ruru.rubato.prototype

import android.util.Log
import com.ruru.rubato.analysis.ml.ModelTiming
import java.util.Locale

/**
 * 試玩原型的量測紀錄（只給原型用）：每一筆同時寫進 logcat（tag [TAG]），「量測」畫面顯示最近一筆。
 * 實機上用 `adb logcat -s RubatoMeasure` 就能整段抄下來。
 */
object Measurements {
    const val TAG = "RubatoMeasure"

    data class Decode(
        val song: String,
        val ms: Long,
        val audioSeconds: Double,
        val sampleRate: Int,
        val decoder: String?,
    )

    data class Analysis(
        val audioSeconds: Double,
        val resampleMs: Long,
        val onsetMs: Long,
        val beatMs: Long,
        val bpm: Double,
        val beats: Int,
        val onsets: Int,
    ) {
        val totalMs: Long get() = resampleMs + onsetMs + beatMs
    }

    /** AI 模型（Basic Pitch、YAMNet）：[timing] 是 ModelAnalyzer 自己量的各段時間 */
    data class Model(
        val audioSeconds: Double,
        val totalMs: Long,
        val timing: ModelTiming,
        val notes: Int,
        val voiceSegments: Int,
        val problems: List<String>,
    )

    /** 規則（ChartGenerator）：[notes] 是範圍內啟用的點，[candidates] 是整首加減的候選池（未啟用） */
    data class Generate(
        val ms: Long,
        val notes: Int,
        val candidates: Int,
        val difficulty: Int,
        val beatsPerPass: Int,
        val sweepMs: Long,
    )

    /** 一局（或暫停時）的畫面、打擊音效、時鐘 */
    data class Play(
        val label: String,
        val frames: FrameStats.Summary,
        val displayHz: Float,
        val requestedHz: Float?,
        val frameApi: String,
        val hits: Int,
        /** 按下的平均偏差（正數是按得晚）和次數 */
        val meanOffsetMs: Double?,
        val offsetCount: Int,
        val deliveryAvgMs: Double,
        val deliveryMaxMs: Double,
        val hitOutputLatencyMs: Double?,
        val hitBurstMs: Double,
        val hitLowLatency: Boolean,
        val hitSampleRate: Int,
        val hitBufferFrames: Int,
        val clockState: String,
        val output: String,
        val hasMusic: Boolean,
        /** 音樂 AudioTrack 的 underrun 次數、目前緩衝（毫秒）、WRITE_BLOCKING 單次最長耗時（毫秒）；沒有音樂是 null */
        val musicUnderruns: Int? = null,
        val musicBufferMs: Int? = null,
        val musicMaxWriteBlockMs: Long? = null,
        val settings: PrototypeSettings,
        val compensationMs: Int = 0,
        val refresh: String = "",
    ) {
        /** 按下到響的估計：觸控送到 App 的時間 ＋ 打擊音效輸出延遲 ＋ 等下一批混音（平均半批） */
        val estimatedTapToSoundMs: Double?
            get() = hitOutputLatencyMs?.let { deliveryAvgMs + it + hitBurstMs / 2 }
    }

    @Volatile
    var decode: Decode? = null
        private set

    @Volatile
    var analysis: Analysis? = null
        private set

    @Volatile
    var model: Model? = null
        private set

    @Volatile
    var generate: Generate? = null
        private set

    @Volatile
    var play: Play? = null
        private set

    fun record(value: Decode) {
        decode = value
        Log.i(
            TAG,
            "decode song=\"${value.song}\" ms=${value.ms} audio=${fmt(value.audioSeconds)}s " +
                "speed=${fmt(value.audioSeconds * 1000 / value.ms.coerceAtLeast(1))}x rate=${value.sampleRate} decoder=${value.decoder}",
        )
    }

    fun record(value: Analysis) {
        analysis = value
        Log.i(
            TAG,
            "analysis audio=${fmt(value.audioSeconds)}s total=${value.totalMs}ms resample=${value.resampleMs}ms " +
                "superflux=${value.onsetMs}ms beats=${value.beatMs}ms bpm=${fmt(value.bpm)} beatCount=${value.beats} onsetCount=${value.onsets}",
        )
    }

    fun record(value: Model) {
        model = value
        val t = value.timing
        Log.i(
            TAG,
            "model audio=${fmt(value.audioSeconds)}s total=${value.totalMs}ms basicPitch=${t.basicPitchMs}ms(${t.basicPitchWindows} windows) " +
                "post=${t.postProcessMs}ms yamnet=${t.yamnetMs}ms(${t.yamnetWindows} windows) notes=${value.notes} " +
                "voiceSegments=${value.voiceSegments} problems=${value.problems}",
        )
    }

    fun record(value: Generate) {
        generate = value
        Log.i(
            TAG,
            "generate ms=${value.ms} notes=${value.notes} candidates=${value.candidates} difficulty=${value.difficulty} " +
                "beatsPerPass=${value.beatsPerPass} sweep=${value.sweepMs}ms",
        )
    }

    fun record(value: Play) {
        play = value
        Log.i(
            TAG,
            "play[${value.label}] ${value.frames.describe()} display=${fmt(value.displayHz.toDouble())}Hz " +
                "requested=${value.requestedHz?.let { fmt(it.toDouble()) } ?: "-"}Hz api=${value.frameApi}",
        )
        Log.i(
            TAG,
            "play[${value.label}] hits=${value.hits} meanOffset=${value.meanOffsetMs?.let { fmt(it) } ?: "-"}ms(n=${value.offsetCount}) delivery avg=${fmt(value.deliveryAvgMs)} max=${fmt(value.deliveryMaxMs)}ms " +
                "hitOutput=${value.hitOutputLatencyMs?.let { fmt(it) } ?: "-"}ms burst=${fmt(value.hitBurstMs)}ms " +
                "tapToSound~${value.estimatedTapToSoundMs?.let { fmt(it) } ?: "-"}ms lowLatency=${value.hitLowLatency} " +
                "rate=${value.hitSampleRate} buffer=${value.hitBufferFrames} clock=${value.clockState} output=${value.output} " +
                "music=${value.hasMusic} musicUnderruns=${value.musicUnderruns ?: "-"} musicBuffer=${value.musicBufferMs ?: "-"}ms musicMaxWriteBlock=${value.musicMaxWriteBlockMs ?: "-"}ms settings=${value.settings}",
        )
    }

    fun fmt(value: Double): String = String.format(Locale.US, "%.1f", value)
}
