package com.ruru.rubato.core.analysis.voice

import kotlin.math.roundToInt

/**
 * 人聲段落的平滑參數（D-56）。數字是初值，原型拿玩家的歌調。
 *
 * @property threshold 一段的人聲分數（[YamnetVoice.vocalScore]）≥ 這個就算有人聲。
 * @property minSegmentMs 比這短的段落翻成前後的判斷、併進去（約 2 段 YAMNet）。
 *   規則那邊會再以小節為單位平滑（研究：至少連續 2 小節才換段），這裡只去掉一下有一下沒有的雜訊。
 */
data class VoiceSmoothing(
    val threshold: Float = 0.2f,
    val minSegmentMs: Int = 1_900,
)

/** 每段 YAMNet 的人聲分數平滑成首尾相接的 [VoiceSegment]（D-56、TQ-06）。 */
object VoiceSmoother {

    /**
     * [scores] 是每段的人聲分數，第 k 段從 k × [hopMs] 毫秒開始；[durationMs] 是整段聲音的長度。
     *
     * 1. 分數 ≥ 門檻的段標成有人聲。
     * 2. 連續同樣判斷的段併成一個段落；比 [VoiceSmoothing.minSegmentMs] 短的段落，從最短的開始翻成相反的判斷、和前後合併，
     *    直到每個段落都夠長（或只剩一個）。同樣短時先處理前面的。
     * 3. 回傳從 0 到 [durationMs] 的段落；confidence 是這個判斷的信心：有人聲＝段落內分數的平均，沒有人聲＝1 − 平均。
     */
    fun segments(
        scores: FloatArray,
        hopMs: Double,
        durationMs: Int,
        params: VoiceSmoothing = VoiceSmoothing(),
    ): List<VoiceSegment> {
        require(hopMs > 0.0) { "hopMs must be positive: $hopMs" }
        val n = scores.size
        if (n == 0 || durationMs <= 0) return emptyList()
        val boundaryMs = { k: Int -> if (k >= n) durationMs else (k * hopMs).roundToInt().coerceAtMost(durationMs) }

        val runs = ArrayList<Run>()
        for (k in 0 until n) {
            val vocal = scores[k] >= params.threshold
            val last = runs.lastOrNull()
            if (last != null && last.vocal == vocal) last.end = k + 1 else runs += Run(k, k + 1, vocal)
        }

        while (runs.size > 1) {
            var shortest = -1
            var shortestMs = Int.MAX_VALUE
            for ((i, run) in runs.withIndex()) {
                val ms = boundaryMs(run.end) - boundaryMs(run.start)
                if (ms < params.minSegmentMs && ms < shortestMs) {
                    shortest = i
                    shortestMs = ms
                }
            }
            if (shortest < 0) break
            flipAndMerge(runs, shortest)
        }

        return runs.map { run ->
            var sum = 0.0
            for (k in run.start until run.end) sum += scores[k]
            val mean = (sum / (run.end - run.start)).toFloat().coerceIn(0f, 1f)
            VoiceSegment(
                startMs = boundaryMs(run.start),
                endMs = boundaryMs(run.end),
                vocal = run.vocal,
                confidence = if (run.vocal) mean else 1f - mean,
            )
        }.filter { it.endMs > it.startMs }
    }

    /** 第 start～end − 1 段 */
    private class Run(val start: Int, var end: Int, var vocal: Boolean)

    private fun flipAndMerge(runs: MutableList<Run>, index: Int) {
        val run = runs[index]
        run.vocal = !run.vocal
        val next = runs.getOrNull(index + 1)
        if (next != null && next.vocal == run.vocal) {
            run.end = next.end
            runs.removeAt(index + 1)
        }
        val prev = runs.getOrNull(index - 1)
        if (prev != null && prev.vocal == run.vocal) {
            prev.end = run.end
            runs.removeAt(index)
        }
    }
}
