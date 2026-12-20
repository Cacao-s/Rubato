package com.ruru.rubato.analysis.ml

import android.content.res.AssetManager
import com.ruru.rubato.core.analysis.pitch.BasicPitchFrames
import com.ruru.rubato.core.analysis.pitch.BasicPitchStitcher
import com.ruru.rubato.core.analysis.pitch.NoteActivations
import com.ruru.rubato.core.analysis.voice.YamnetVoice

/**
 * Basic Pitch 逐段推論、拼接（D-42、D-43）：輸入 `input_2`（43,844 個樣本），輸出 `note`、`onset`、`contour`（172 個 frame）。
 * `contour` 要給 buffer 才跑得動，但後處理用不到，不讀。
 */
internal class BasicPitchRunner(private val model: LiteRtModel) : AutoCloseable {

    /** [audio] 是單聲道 22,050 Hz；每跑完一段呼叫 [onWindow]（第幾段做完、總共幾段），要取消就在裡面丟例外。 */
    fun run(audio: FloatArray, onWindow: (done: Int, total: Int) -> Unit): NoteActivations {
        val stitcher = BasicPitchStitcher(audio.size)
        val window = FloatArray(BasicPitchFrames.WINDOW_SAMPLES)
        for (w in 0 until stitcher.windowCount) {
            BasicPitchFrames.fillWindow(audio, w, window)
            model.run(window)
            stitcher.put(w, model.output(NOTE), model.output(ONSET))
            onWindow(w + 1, stitcher.windowCount)
        }
        return stitcher.result()
    }

    override fun close() = model.close()

    companion object {
        const val ASSET = "models/nmp.tflite"
        private const val NOTE = 0
        private const val ONSET = 1

        fun load(assets: AssetManager, path: String, threads: Int) = BasicPitchRunner(
            LiteRtModel.interpreter(assets, path, "serving_default", "input_2", listOf("note", "onset", "contour"), threads),
        )
    }
}

/** YAMNet 逐段推論（D-56）：輸入 15,600 個 16 kHz 樣本，輸出 521 類的分數；每段只留人聲分數。 */
internal class YamnetRunner(private val model: LiteRtModel) : AutoCloseable {

    /** [audio16k] 是 16 kHz 單聲道；不重疊、每 0.975 秒一段。回傳每段的人聲分數。 */
    fun run(audio16k: FloatArray, onWindow: (done: Int, total: Int) -> Unit): FloatArray {
        val count = YamnetVoice.windowCount(audio16k.size)
        val scores = FloatArray(count)
        val window = FloatArray(YamnetVoice.WINDOW_SAMPLES)
        var scoreOutput = -1
        for (w in 0 until count) {
            YamnetVoice.fillWindow(audio16k, w, window)
            model.run(window)
            if (scoreOutput < 0) {
                scoreOutput = (0 until model.outputCount).firstOrNull { model.output(it).size == YamnetVoice.CLASS_COUNT }
                    ?: error("no output with ${YamnetVoice.CLASS_COUNT} class scores")
            }
            scores[w] = YamnetVoice.vocalScore(model.output(scoreOutput))
            onWindow(w + 1, count)
        }
        return scores
    }

    override fun close() = model.close()

    companion object {
        const val ASSET = "models/yamnet.tflite"

        fun load(assets: AssetManager, path: String, threads: Int) =
            YamnetRunner(LiteRtModel.compiled(assets, path, threads))
    }
}
