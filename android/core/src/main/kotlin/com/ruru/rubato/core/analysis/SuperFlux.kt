package com.ruru.rubato.core.analysis

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 起音曲線的頻段（D-40）：全頻帶給節拍追蹤和時間修正，低、中、高給鼓點和重要度。 */
enum class OnsetBand { FULL, LOW, MID, HIGH }

/**
 * 一個起音。
 *
 * @property frame 起音曲線的第幾格（每格 1 ÷ [OnsetAnalysis.frameRate] 秒）。
 * @property timeSec 相對分析音訊第 0 個樣本的秒數。
 * @property strength 該頻段起音曲線在這一格的值（SuperFlux 的對數頻譜增量總和，沒有上限）。
 */
data class Onset(val frame: Int, val timeSec: Double, val strength: Float, val band: OnsetBand) {
    val timeMs: Int get() = (timeSec * 1000.0).roundToInt()
}

/**
 * SuperFlux 的結果：四條起音曲線和各自挑出的起音。
 *
 * @property timeOffsetSec 第 0 格的時間；第 k 格是 k ÷ [frameRate] ＋ 這個值（見 [SuperFluxConfig.timeOffsetSec]）。
 */
class OnsetAnalysis(
    val frameRate: Double,
    val timeOffsetSec: Double,
    private val envelopes: Map<OnsetBand, FloatArray>,
    /** 所有頻段的起音，照格數、再照頻段排。 */
    val onsets: List<Onset>,
) {
    val frameCount: Int get() = envelopes.getValue(OnsetBand.FULL).size

    fun envelope(band: OnsetBand): FloatArray = envelopes.getValue(band)

    fun onsets(band: OnsetBand): List<Onset> = onsets.filter { it.band == band }

    fun frameTimeSec(frame: Int): Double = frame / frameRate + timeOffsetSec
}

/**
 * SuperFlux 參數（D-40）。預設值照作者參考程式（Böck & Widmer 2013，CPJKU/SuperFlux），
 * 窗長和頻帶上限改成 22,050 Hz 的版本。
 */
data class SuperFluxConfig(
    /** 窗長（樣本），22,050 Hz 時 1,024 點約 46 ms，和作者 44.1 kHz 的 2,048 點一樣長。 */
    val frameSize: Int = 1024,
    /** 每秒幾格。 */
    val frameRate: Double = 200.0,
    /** 對數頻帶：每個八度幾個濾波器。 */
    val bandsPerOctave: Int = 24,
    val minFreq: Double = 30.0,
    /** 頻帶上限，超過 Nyquist 時用 Nyquist。 */
    val maxFreq: Double = 17_000.0,
    /** 低頻、中頻的上界（看濾波器的中心頻率）；高頻到 Nyquist。 */
    val lowBandMaxHz: Double = 150.0,
    val midBandMaxHz: Double = 5_000.0,
    /** 頻率方向的最大值濾波寬度（頻帶數，奇數）。 */
    val maxFilterBands: Int = 3,
    /**
     * 量值先乘這個數再取 log10(x + 1)。作者的設定是 44.1 kHz、2,048 點；同樣長的窗在 22,050 Hz 只有 1,024 點，
     * 量值少一半，乘回來門檻 1.1 才能沿用。
     */
    val magnitudeScale: Float = 2f,
    /** 挑峰值：高於前 0.15 秒平均值多少。 */
    val threshold: Float = 1.1f,
    val preAvgSec: Double = 0.15,
    val preMaxSec: Double = 0.01,
    val postMaxSec: Double = 0.05,
    /** 同一頻段在這段時間內只算一個起音。 */
    val combineSec: Double = 0.03,
    /**
     * 每一格的時間往後挪多少。居中的 46 ms 窗在起音還沒到窗中心時，對數頻譜就已經跳最多，
     * 峰值比實際起音早：合成訊號量到靜音中早 10 ms、有背景聲時早 5 ms，取中間 7.5 ms（作者程式的 delay 參數）。
     */
    val timeOffsetSec: Double = 0.0075,
)

/**
 * SuperFlux 起音偵測（D-40）：分窗 → FFT → 對數頻帶 → 頻率方向最大值濾波 → 和前幾格比、只留變大的部分 → 加總 → 挑峰值。
 * 頻帶依中心頻率分成低、中、高三組，各加總成一條曲線；全頻帶曲線是三組相加。
 */
class SuperFlux(val config: SuperFluxConfig = SuperFluxConfig()) {

    fun analyze(samples: FloatArray, sampleRate: Int = AnalysisAudio.SAMPLE_RATE): OnsetAnalysis {
        val n = config.frameSize
        val hop = sampleRate / config.frameRate
        val frames = ceil(samples.size / hop).toInt()
        val window = FloatArray(n) { (0.5 - 0.5 * cos(2.0 * PI * it / (n - 1))).toFloat() }
        val diffFrames = diffFrames(window, hop)
        val bank = LogFilterbank(
            numBins = n / 2,
            binHz = sampleRate.toDouble() / n,
            bandsPerOctave = config.bandsPerOctave,
            minFreq = config.minFreq,
            maxFreq = min(config.maxFreq, sampleRate / 2.0),
        )
        val group = IntArray(bank.size) {
            val hz = bank.centerHz[it]
            when {
                hz < config.lowBandMaxHz -> 1
                hz < config.midBandMaxHz -> 2
                else -> 3
            }
        }

        val fft = Radix2RealFft(n)
        val frame = FloatArray(n)
        val re = FloatArray(n / 2 + 1)
        val im = FloatArray(n / 2 + 1)
        val magnitude = FloatArray(n / 2)
        val current = FloatArray(bank.size)
        // 前 diffFrames 格的最大值濾波結果，第 k 格放在 k % diffFrames；開頭之前當作靜音（全 0）
        val history = Array(diffFrames) { FloatArray(bank.size) }
        val curves = Array(4) { FloatArray(frames) }
        val radius = config.maxFilterBands / 2

        for (k in 0 until frames) {
            val start = floor(k * hop).toInt() - n / 2
            for (i in 0 until n) {
                val idx = start + i
                frame[i] = if (idx >= 0 && idx < samples.size) samples[idx] * window[i] else 0f
            }
            fft.forward(frame, re, im)
            for (b in 0 until n / 2) {
                magnitude[b] = sqrt(re[b] * re[b] + im[b] * im[b]) * config.magnitudeScale
            }
            bank.apply(magnitude, current)
            for (b in current.indices) current[b] = log10(current[b] + 1f)

            val previous = history[k % diffFrames]
            var low = 0f
            var mid = 0f
            var high = 0f
            for (b in current.indices) {
                val d = current[b] - previous[b]
                if (d > 0f) {
                    when (group[b]) {
                        1 -> low += d
                        2 -> mid += d
                        else -> high += d
                    }
                }
            }
            curves[OnsetBand.LOW.ordinal][k] = low
            curves[OnsetBand.MID.ordinal][k] = mid
            curves[OnsetBand.HIGH.ordinal][k] = high
            curves[OnsetBand.FULL.ordinal][k] = low + mid + high

            for (b in current.indices) {
                var m = current[b]
                for (j in max(0, b - radius)..min(current.size - 1, b + radius)) {
                    if (current[j] > m) m = current[j]
                }
                previous[b] = m
            }
        }

        val fps = config.frameRate
        val picker = PeakPicker(
            threshold = config.threshold,
            preAvg = (config.preAvgSec * fps).roundToInt(),
            preMax = (config.preMaxSec * fps).roundToInt(),
            postMax = (config.postMaxSec * fps).roundToInt(),
            combineSec = config.combineSec,
            frameRate = fps,
        )
        val onsets = ArrayList<Onset>()
        val envelopes = HashMap<OnsetBand, FloatArray>()
        for (band in OnsetBand.entries) {
            val curve = curves[band.ordinal]
            envelopes[band] = curve
            for (f in picker.pick(curve)) onsets += Onset(f, f / fps + config.timeOffsetSec, curve[f], band)
        }
        onsets.sortWith(compareBy({ it.frame }, { it.band.ordinal }))
        return OnsetAnalysis(fps, config.timeOffsetSec, envelopes, onsets)
    }

    /** 和前幾格比：窗的值第一次超過 0.5 的位置到窗中心的距離，換成格數（至少 1）。 */
    private fun diffFrames(window: FloatArray, hop: Double): Int {
        val firstAbove = window.indexOfFirst { it > 0.5f }
        val diffSamples = window.size / 2 - firstAbove
        return max(1, (diffSamples / hop).roundToInt())
    }
}

/**
 * 對數頻率的三角形濾波器組：以 440 Hz 為基準、每八度 [bandsPerOctave] 個頻率，換成 FFT bin 後去掉重複，
 * 相鄰三個 bin 組成一個三角形（起點權重 0、中心 1、終點不含）。低頻 bin 太疏時一個濾波器就是一個 bin。
 */
internal class LogFilterbank(
    numBins: Int,
    binHz: Double,
    bandsPerOctave: Int,
    minFreq: Double,
    maxFreq: Double,
) {
    private val starts: IntArray
    private val weights: Array<FloatArray>
    val centerHz: DoubleArray
    val size: Int

    init {
        val factor = Math.pow(2.0, 1.0 / bandsPerOctave)
        val freqs = ArrayList<Double>()
        var f = 440.0
        freqs += f
        while (f <= maxFreq) {
            f *= factor
            freqs += f
        }
        f = 440.0
        while (f >= minFreq) {
            f /= factor
            freqs += f
        }
        val bins = freqs.map { Math.rint(it / binHz).toInt() }.distinct().sorted().filter { it < numBins }
        size = bins.size - 2
        require(size >= 3) { "filterbank needs at least 3 bands" }
        starts = IntArray(size)
        centerHz = DoubleArray(size)
        weights = Array(size) { b ->
            val start = bins[b]
            val mid = bins[b + 1]
            val stop = bins[b + 2]
            starts[b] = start
            centerHz[b] = mid * binHz
            FloatArray(stop - start) { i ->
                val bin = start + i
                if (bin < mid) {
                    (bin - start).toFloat() / (mid - start)
                } else {
                    1f - (bin - mid).toFloat() / (stop - mid)
                }
            }
        }
    }

    fun apply(magnitude: FloatArray, out: FloatArray) {
        for (b in 0 until size) {
            val w = weights[b]
            val s = starts[b]
            var acc = 0f
            for (i in w.indices) acc += w[i] * magnitude[s + i]
            out[b] = acc
        }
    }
}

/**
 * SuperFlux 的挑峰值：這一格是 [n − preMax, n + postMax] 的最大值，而且 ≥ [n − preAvg, n] 的平均 ＋ [threshold]；
 * 範圍外當 0。和上一個保留的起音相距不超過 [combineSec] 的丟掉。
 */
internal class PeakPicker(
    private val threshold: Float,
    private val preAvg: Int,
    private val preMax: Int,
    private val postMax: Int,
    private val combineSec: Double,
    private val frameRate: Double,
) {
    fun pick(x: FloatArray): IntArray {
        val n = x.size
        val avgLength = preAvg + 1
        val result = ArrayList<Int>()
        var runningSum = 0.0
        var lastKept = Int.MIN_VALUE
        for (i in 0 until n) {
            runningSum += x[i]
            if (i - avgLength >= 0) runningSum -= x[i - avgLength]
            val v = x[i]
            if (v <= 0f) continue
            var isMax = true
            for (j in max(0, i - preMax)..min(n - 1, i + postMax)) {
                if (x[j] > v) {
                    isMax = false
                    break
                }
            }
            if (!isMax) continue
            val mean = runningSum / avgLength
            if (v < mean + threshold) continue
            if (lastKept != Int.MIN_VALUE && (i - lastKept) / frameRate <= combineSec) continue
            result += i
            lastKept = i
        }
        return result.toIntArray()
    }
}
