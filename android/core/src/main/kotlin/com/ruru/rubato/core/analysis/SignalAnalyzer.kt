package com.ruru.rubato.core.analysis

import java.nio.ShortBuffer

/**
 * 訊號處理的結果（D-38～D-41）。
 *
 * @property audio 分析用的聲音：單聲道 22,050 Hz float，Basic Pitch 之後也吃這一份。
 */
class SignalAnalysis(
    val audio: FloatArray,
    val onsets: OnsetAnalysis,
    val beats: BeatGrid,
) {
    val sampleRate: Int get() = AnalysisAudio.SAMPLE_RATE
}

/**
 * 訊號處理整段：重取樣 → SuperFlux 起音 → 速度與節拍。所有時間都相對輸入 PCM 的第 0 個樣本。
 * 要分段顯示進度或取消時，呼叫端可以自己依序呼叫 [AnalysisAudio]、[SuperFlux]、[BeatTracker]。
 */
class SignalAnalyzer(
    private val superFlux: SuperFlux = SuperFlux(),
    private val beatTracker: BeatTracker = BeatTracker(),
) {
    /** [pcm] 是交錯排列的 16-bit PCM，[sampleRate] 是原取樣率。 */
    fun analyze(pcm: ShortArray, channels: Int, sampleRate: Int): SignalAnalysis =
        analyze(AnalysisAudio.fromPcm16(pcm, channels, sampleRate))

    /**
     * 同上，讀 [pcm] 的 position～limit（例如音訊引擎的 `DecodedPcm.samples`）。
     * 時間相對 position 那個 frame；換成歌的時間要再加上那個 frame 的時間（`DecodedPcm.startUs`）。
     */
    fun analyze(pcm: ShortBuffer, channels: Int, sampleRate: Int): SignalAnalysis =
        analyze(AnalysisAudio.fromPcm16(pcm, channels, sampleRate))

    /** [audio] 已經是單聲道 22,050 Hz。 */
    fun analyze(audio: FloatArray): SignalAnalysis {
        val onsets = superFlux.analyze(audio, AnalysisAudio.SAMPLE_RATE)
        return SignalAnalysis(audio, onsets, beatTracker.track(onsets))
    }
}
