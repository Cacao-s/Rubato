package com.ruru.rubato.core.analysis

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 節拍格線（D-41、D-57）。
 *
 * @property bpm 代表速度：每 4 拍跨距的中位數換算（拍點不到 5 個時用單一拍距）；沒有拍時是 0。給判定線和顯示用。
 * @property tempoEstimate librosa tempo() 對整首的估計（自相關＋先驗），只當參考。
 * @property variable 局部速度（8 秒窗）和整首差超過門檻，拍點改用隨時間變的速度追。
 * @property beatFrames 每一拍在起音曲線的第幾格。
 * @property beatTimesSec 每一拍相對分析音訊第 0 個樣本的秒數，遞增。
 * @property downbeatIndices 小節頭在 [beatTimesSec] 的索引（假設 4/4），遞增。
 */
class BeatGrid(
    val bpm: Double,
    val tempoEstimate: Double,
    val variable: Boolean,
    val beatFrames: IntArray,
    val beatTimesSec: DoubleArray,
    val downbeatIndices: IntArray,
) {
    /** 每一拍的整數毫秒（譜面 `timing.beats` 用）。 */
    val beatTimesMs: IntArray get() = IntArray(beatTimesSec.size) { (beatTimesSec[it] * 1000.0).roundToInt() }

    companion object {
        val EMPTY = BeatGrid(0.0, 0.0, false, IntArray(0), DoubleArray(0), IntArray(0))
    }
}

/** 節拍追蹤的參數（D-41）。 */
data class BeatTrackerConfig(
    /** 速度先驗的中心（log2 軸上的高斯，標準差 1 個八度）。 */
    val startBpm: Double = 120.0,
    /** 拍距要多接近估到的速度（librosa 預設）。 */
    val tightness: Double = 100.0,
    /** 局部速度和整首速度差超過這個比例，就改用隨時間變的速度再追一次（初值 4%）。 */
    val variableTempoRatio: Double = 0.04,
    /** 一小節幾拍，找小節頭用。 */
    val beatsPerBar: Int = 4,
)

/**
 * 速度與節拍（D-41）：先用 librosa 的 tempo() 估整首一個速度、用 Ellis 動態規劃追拍；
 * 局部速度變化超過門檻時改用每格各自的速度再追一次。小節頭取低頻起音加總最大的相位。
 */
class BeatTracker(val config: BeatTrackerConfig = BeatTrackerConfig()) {

    /** 用 SuperFlux 的全頻帶曲線追拍、低頻曲線找小節頭。 */
    fun track(onsets: OnsetAnalysis): BeatGrid = track(
        envelope = onsets.envelope(OnsetBand.FULL),
        frameRate = onsets.frameRate,
        timeOffsetSec = onsets.timeOffsetSec,
        downbeatEnvelope = onsets.envelope(OnsetBand.LOW),
    )

    /**
     * @param envelope 起音曲線，每秒 [frameRate] 格，第 k 格的時間是 k ÷ frameRate ＋ [timeOffsetSec]。
     * @param downbeatEnvelope 找小節頭用的曲線（低頻），沒有就用 [envelope]。
     */
    fun track(
        envelope: FloatArray,
        frameRate: Double,
        timeOffsetSec: Double = 0.0,
        downbeatEnvelope: FloatArray? = null,
    ): BeatGrid {
        if (envelope.none { it != 0f }) return BeatGrid.EMPTY

        val winLength = (AC_SIZE_SEC * frameRate).toInt()
        val stride = max(1, (TEMPOGRAM_STRIDE_SEC * frameRate).roundToInt())
        val tempogram = LibrosaBeat.tempogram(envelope, winLength, stride)
        val bpms = LibrosaBeat.tempoFrequencies(winLength, frameRate)
        val prior = LibrosaBeat.logPrior(bpms, config.startBpm, STD_BPM, MAX_TEMPO)

        val mean = DoubleArray(winLength)
        for (col in tempogram.columns) for (l in 0 until winLength) mean[l] += col[l]
        for (l in 0 until winLength) mean[l] /= tempogram.columns.size
        val globalTempo = LibrosaBeat.bestTempo(mean, bpms, prior)

        val local = localTempo(tempogram, bpms, prior, globalTempo, columnsPerSec = frameRate / stride)
        val variable = local.any { abs(it / globalTempo - 1.0) > config.variableTempoRatio }
        val bpmPerFrame = if (variable) {
            DoubleArray(envelope.size) { local[min(local.size - 1, (it.toDouble() / stride).roundToInt())] }
        } else {
            doubleArrayOf(globalTempo)
        }
        val frames = LibrosaBeat.beatTrack(envelope, frameRate, bpmPerFrame, config.tightness, trim = true)
        val times = DoubleArray(frames.size) { frames[it] / frameRate + timeOffsetSec }
        return BeatGrid(
            bpm = representativeBpm(times, globalTempo),
            tempoEstimate = globalTempo,
            variable = variable,
            beatFrames = frames,
            beatTimesSec = times,
            downbeatIndices = downbeats(frames, downbeatEnvelope ?: envelope, envelope),
        )
    }

    /**
     * 每一欄的局部速度（librosa tempo(aggregate=None) 的作法），再做三件事讓它能拿來判斷「速度有沒有變」：
     * 折到整首速度的同一個八度（一半、兩倍不算變速）；窗內幾乎沒有起音的欄用整首速度；取前後 1.5 秒的中位數去掉單點跳動。
     */
    private fun localTempo(
        tempogram: Tempogram,
        bpms: DoubleArray,
        prior: DoubleArray,
        globalTempo: Double,
        columnsPerSec: Double,
    ): DoubleArray {
        val energies = tempogram.energy.sorted()
        val medianEnergy = energies[energies.size / 2]
        val folded = DoubleArray(tempogram.columns.size) { c ->
            if (tempogram.energy[c] < MIN_ENERGY_RATIO * medianEnergy) {
                globalTempo
            } else {
                var ratio = LibrosaBeat.bestTempo(tempogram.columns[c], bpms, prior) / globalTempo
                while (ratio > SQRT2) ratio /= 2.0
                while (ratio < 1.0 / SQRT2) ratio *= 2.0
                globalTempo * ratio
            }
        }
        val radius = (LOCAL_MEDIAN_SEC * columnsPerSec).roundToInt()
        return DoubleArray(folded.size) { c ->
            val from = max(0, c - radius)
            val to = min(folded.size - 1, c + radius)
            val window = folded.copyOfRange(from, to + 1).sorted()
            window[window.size / 2]
        }
    }

    /** 代表速度（D-41「拍距的中位數換算」）：拍點只落在 5 ms 的格子上，改用每 4 拍跨距 ÷ 4 的中位數，誤差小很多。 */
    private fun representativeBpm(times: DoubleArray, fallback: Double): Double {
        if (times.size < 2) return fallback
        val span = if (times.size >= 5) 4 else 1
        val periods = (0 until times.size - span).map { (times[it + span] - times[it]) / span }.sorted()
        val median = if (periods.size % 2 == 1) {
            periods[periods.size / 2]
        } else {
            0.5 * (periods[periods.size / 2 - 1] + periods[periods.size / 2])
        }
        return 60.0 / median
    }

    /**
     * 小節頭（D-41）：拍子照 [BeatTrackerConfig.beatsPerBar] 分相位，取低頻起音（拍點前後 2 格的最大值）加總最大的相位；
     * 低頻沒有起音時改用全頻帶。同分取最前面的相位。
     */
    private fun downbeats(frames: IntArray, lowEnvelope: FloatArray, fullEnvelope: FloatArray): IntArray {
        val perBar = config.beatsPerBar
        if (frames.isEmpty() || perBar < 1) return IntArray(0)
        var sums = phaseSums(frames, lowEnvelope, perBar)
        if (sums.all { it == 0.0 }) sums = phaseSums(frames, fullEnvelope, perBar)
        var best = 0
        for (p in 1 until perBar) if (sums[p] > sums[best]) best = p
        return (best until frames.size step perBar).toList().toIntArray()
    }

    private fun phaseSums(frames: IntArray, envelope: FloatArray, perBar: Int): DoubleArray {
        val sums = DoubleArray(perBar)
        for ((i, f) in frames.withIndex()) {
            var peak = 0f
            for (j in max(0, f - DOWNBEAT_REACH)..min(envelope.size - 1, f + DOWNBEAT_REACH)) peak = max(peak, envelope[j])
            sums[i % perBar] += peak
        }
        return sums
    }

    private companion object {
        /** librosa tempo() 預設：自相關看 8 秒、先驗標準差 1 個八度、上限 320 BPM。 */
        const val AC_SIZE_SEC = 8.0
        const val STD_BPM = 1.0
        const val MAX_TEMPO = 320.0

        /** tempogram 每 0.1 秒算一欄（librosa 每格一欄）；8 秒的窗裡差 0.1 秒，結果幾乎一樣。 */
        const val TEMPOGRAM_STRIDE_SEC = 0.1

        /** 窗內能量低於全部欄中位數 10% 的欄，局部速度不可信。 */
        const val MIN_ENERGY_RATIO = 0.1

        /** 局部速度取前後 1.5 秒的中位數。 */
        const val LOCAL_MEDIAN_SEC = 1.5

        const val DOWNBEAT_REACH = 2

        val SQRT2 = sqrt(2.0)
    }
}
