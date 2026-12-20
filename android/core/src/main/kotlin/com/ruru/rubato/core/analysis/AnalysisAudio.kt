package com.ruru.rubato.core.analysis

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 分析用的聲音（D-38）：播放用的 16-bit PCM 轉成單聲道 22,050 Hz float。
 * Basic Pitch、SuperFlux 都吃這一份；時間 0 點和輸入相同（D-30）。
 */
object AnalysisAudio {
    const val SAMPLE_RATE = 22_050

    /**
     * [pcm] 是交錯排列的 16-bit PCM（立體聲為 L、R、L、R…），[sampleRate] 是原取樣率。
     * 回傳單聲道 22,050 Hz、範圍 −1～1 的 float；第 0 個樣本對齊輸入的第 0 個樣本。
     */
    fun fromPcm16(pcm: ShortArray, channels: Int, sampleRate: Int): FloatArray {
        val mono = downmix(pcm, channels)
        return if (sampleRate == SAMPLE_RATE) mono else Resampler(sampleRate, SAMPLE_RATE).process(mono)
    }

    /** 各聲道平均成單聲道（立體聲＝（左＋右）÷ 2），再除以 32,768。 */
    fun downmix(pcm: ShortArray, channels: Int): FloatArray {
        require(channels >= 1) { "channels must be >= 1: $channels" }
        require(pcm.size % channels == 0) { "pcm length ${pcm.size} is not a multiple of $channels channels" }
        val frames = pcm.size / channels
        val scale = 1f / (32_768f * channels)
        val out = FloatArray(frames)
        for (i in 0 until frames) {
            var sum = 0
            val base = i * channels
            for (c in 0 until channels) sum += pcm[base + c]
            out[i] = sum * scale
        }
        return out
    }
}

/**
 * Windowed-sinc 多相重取樣，Kaiser 窗（Smith，Digital Audio Resampling；D-38）。
 *
 * 濾波器以每個輸出樣本的時間點為中心、左右對稱，沒有延遲：輸出第 n 個樣本對齊輸入時間 n × [fromRate] ÷ [toRate]。
 * 降頻時截止頻率是輸出 Nyquist 的 [rolloff] 倍，擋掉會折回來的高頻。
 *
 * @param zeroCrossings 濾波器每邊包含幾個 sinc 零點，越多越陡、越慢。
 * @param beta Kaiser 窗的 β；8.6 約 −86 dB 旁瓣。
 */
class Resampler(
    val fromRate: Int,
    val toRate: Int,
    zeroCrossings: Int = 16,
    rolloff: Double = 0.9,
    private val beta: Double = 8.6,
) {
    private val up: Int
    private val down: Int
    private val cutoff: Double
    private val halfWidth: Double
    private val reach: Int
    private val taps: Int
    private val i0Beta = besselI0(beta)
    private val table: Array<FloatArray>?

    init {
        require(fromRate > 0 && toRate > 0) { "rates must be positive: $fromRate -> $toRate" }
        require(zeroCrossings > 0 && rolloff > 0.0 && rolloff <= 1.0)
        val g = gcd(fromRate, toRate)
        up = toRate / g
        down = fromRate / g
        // 每個輸入樣本幾個週期
        cutoff = 0.5 * min(1.0, toRate.toDouble() / fromRate) * rolloff
        halfWidth = zeroCrossings / (2.0 * cutoff)
        reach = ceil(halfWidth).toInt() + 1
        taps = 2 * reach + 1
        table = if (up <= MAX_TABLE_PHASES) Array(up) { phaseTaps(it) } else null
    }

    /** 輸出長度＝⌈輸入長度 × to ÷ from⌉。 */
    fun outputLength(inputLength: Int): Int = ((inputLength.toLong() * up + down - 1) / down).toInt()

    fun process(input: FloatArray): FloatArray {
        val outLength = outputLength(input.size)
        val out = FloatArray(outLength)
        for (n in 0 until outLength) {
            val pos = n.toLong() * down
            val base = (pos / up).toInt()
            val phase = (pos % up).toInt()
            val h = table?.get(phase) ?: phaseTaps(phase)
            val first = base - reach
            var acc = 0f
            if (first >= 0 && first + taps <= input.size) {
                for (m in 0 until taps) acc += input[first + m] * h[m]
            } else {
                for (m in 0 until taps) {
                    val k = first + m
                    if (k >= 0 && k < input.size) acc += input[k] * h[m]
                }
            }
            out[n] = acc
        }
        return out
    }

    /** 相位 phase／up 的係數：h[m] 乘在輸入 base − reach + m 上；總和正規化成 1（直流增益 1）。 */
    private fun phaseTaps(phase: Int): FloatArray {
        val frac = phase.toDouble() / up
        val h = DoubleArray(taps)
        var sum = 0.0
        for (m in 0 until taps) {
            val d = frac + reach - m
            h[m] = kernel(d)
            sum += h[m]
        }
        return FloatArray(taps) { (h[it] / sum).toFloat() }
    }

    private fun kernel(d: Double): Double {
        val ad = abs(d)
        if (ad >= halfWidth) return 0.0
        val x = 2.0 * cutoff * d
        val sinc = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)
        val r = ad / halfWidth
        return 2.0 * cutoff * sinc * besselI0(beta * sqrt(1.0 - r * r)) / i0Beta
    }

    private companion object {
        const val MAX_TABLE_PHASES = 4096

        fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

        fun besselI0(x: Double): Double {
            var sum = 1.0
            var term = 1.0
            val q = x * x / 4.0
            var k = 1
            while (term > 1e-12 * sum) {
                term *= q / (k.toDouble() * k)
                sum += term
                k++
            }
            return sum
        }
    }
}
