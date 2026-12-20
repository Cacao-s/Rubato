package com.ruru.rubato.core.analysis.voice

import com.ruru.rubato.core.analysis.AnalysisAudio
import com.ruru.rubato.core.analysis.Resampler
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * YAMNet 判斷有沒有人聲（D-56）：輸入、分段、類別對應。
 * 模型一次吃 [WINDOW_SAMPLES] 個 16 kHz 樣本（0.975 秒），輸出 521 類的分數（0～1，各類獨立）。
 */
object YamnetVoice {
    const val SAMPLE_RATE = 16_000
    const val WINDOW_SAMPLES = 15_600
    const val CLASS_COUNT = 521

    /**
     * 跟人聲有關的類別（`research/tech-analysis.md`〈4. 有沒有人聲〉，索引照 `yamnet_class_map.csv`）：
     * Singing 24、Choir 25、Child singing 29、Synthetic singing 30、Rapping 31、Humming 32、Vocal music 249。
     * Speech（0）不算：研究只列唱歌、饒舌、哼唱。
     */
    val VOCAL_CLASSES: IntArray = intArrayOf(24, 25, 29, 30, 31, 32, 249)

    /** 分析用的聲音（單聲道 22,050 Hz）重取樣成 16 kHz；第 0 個樣本對齊。 */
    fun resample(audio: FloatArray): FloatArray = Resampler(AnalysisAudio.SAMPLE_RATE, SAMPLE_RATE).process(audio)

    /** 16 kHz 的 [length] 個樣本，每 [hop] 個樣本切一段要幾段；最後不滿一段的補 0 也算。 */
    fun windowCount(length: Int, hop: Int = WINDOW_SAMPLES): Int {
        require(hop > 0)
        return if (length <= 0) 0 else (length + hop - 1) / hop
    }

    /** 第 [index] 段（從 index × hop 開始）放進 [dest]，超出範圍補 0。 */
    fun fillWindow(audio: FloatArray, index: Int, dest: FloatArray, hop: Int = WINDOW_SAMPLES) {
        require(dest.size == WINDOW_SAMPLES) { "window must be $WINDOW_SAMPLES samples: ${dest.size}" }
        val start = index.toLong() * hop
        dest.fill(0f)
        val count = (minOf(audio.size.toLong(), start + WINDOW_SAMPLES) - start).toInt()
        if (count > 0) System.arraycopy(audio, start.toInt(), dest, 0, count)
    }

    /** 一段的人聲分數：人聲類別裡最高的那個。 */
    fun vocalScore(scores: FloatArray): Float {
        require(scores.size == CLASS_COUNT) { "scores must have $CLASS_COUNT classes: ${scores.size}" }
        var best = 0f
        for (c in VOCAL_CLASSES) best = max(best, scores[c])
        return best
    }

    /** 每段的開始時間（毫秒）。 */
    fun windowStartMs(index: Int, hop: Int = WINDOW_SAMPLES): Int = (index.toLong() * hop * 1000.0 / SAMPLE_RATE).roundToInt()
}
