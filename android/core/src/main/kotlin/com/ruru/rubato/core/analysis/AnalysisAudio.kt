package com.ruru.rubato.core.analysis

import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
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
    fun fromPcm16(pcm: ShortArray, channels: Int, sampleRate: Int): FloatArray =
        fromPcm16(ShortBuffer.wrap(pcm), channels, sampleRate)

    /**
     * 同上，直接讀 [pcm] 的 position～limit（例如音訊引擎放在 heap 外的 `DecodedPcm.samples`），不改它的 position。
     * 一邊轉單聲道一邊重取樣，不另外留一份原取樣率的單聲道。
     */
    fun fromPcm16(pcm: ShortBuffer, channels: Int, sampleRate: Int): FloatArray {
        require(channels >= 1) { "channels must be >= 1: $channels" }
        require(pcm.remaining() % channels == 0) { "pcm length ${pcm.remaining()} is not a multiple of $channels channels" }
        val frames = pcm.remaining() / channels
        val origin = pcm.position()
        val scale = 1f / (32_768f * channels)
        val read = { start: Int, dest: FloatArray, offset: Int, count: Int ->
            for (i in 0 until count) {
                val base = origin + (start + i) * channels
                var sum = 0
                for (c in 0 until channels) sum += pcm.get(base + c)
                dest[offset + i] = sum * scale
            }
        }
        if (sampleRate == SAMPLE_RATE) {
            return FloatArray(frames).also { read(0, it, 0, frames) }
        }
        return Resampler(sampleRate, SAMPLE_RATE).process(frames, read)
    }

    /** 各聲道平均成單聲道（立體聲＝（左＋右）÷ 2），再除以 32,768；不重取樣。 */
    fun downmix(pcm: ShortArray, channels: Int): FloatArray = fromPcm16(pcm, channels, SAMPLE_RATE)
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

    /** The weights around an output frame that falls on an input frame: symmetric, an odd number of them. */
    fun filter(): FloatArray = phaseTaps(0)

    /** 輸出長度＝⌈輸入長度 × to ÷ from⌉。 */
    fun outputLength(inputLength: Int): Int = ((inputLength.toLong() * up + down - 1) / down).toInt()

    fun process(input: FloatArray): FloatArray =
        process(input.size) { start, dest, offset, count -> System.arraycopy(input, start, dest, offset, count) }

    /**
     * 分段重取樣：每段需要的輸入由 [read] 填進暫存（start 起 count 個樣本放到 dest 的 offset），範圍外補 0。
     * 讓呼叫端可以邊讀邊轉，不用先把整段輸入準備成一個陣列。
     */
    fun process(inputLength: Int, read: (start: Int, dest: FloatArray, offset: Int, count: Int) -> Unit): FloatArray {
        val outLength = outputLength(inputLength)
        val out = FloatArray(outLength)
        var scratch = FloatArray(0)
        var n0 = 0
        while (n0 < outLength) {
            val n1 = min(outLength, n0 + BLOCK)
            // 這一段輸出用到的輸入：first..last（含），超出 0..inputLength−1 的部分是 0
            val first = baseOf(n0) - reach
            val last = baseOf(n1 - 1) - reach + taps - 1
            val length = last - first + 1
            if (scratch.size < length) scratch = FloatArray(length)
            scratch.fill(0f, 0, length)
            val lo = max(0, first)
            val hi = min(inputLength - 1, last)
            if (hi >= lo) read(lo, scratch, lo - first, hi - lo + 1)
            for (n in n0 until n1) {
                val pos = n.toLong() * down
                val phase = (pos % up).toInt()
                val h = table?.get(phase) ?: phaseTaps(phase)
                val offset = (pos / up).toInt() - reach - first
                var acc = 0f
                for (m in 0 until taps) acc += scratch[offset + m] * h[m]
                out[n] = acc
            }
            n0 = n1
        }
        return out
    }

    private fun baseOf(n: Int): Int = (n.toLong() * down / up).toInt()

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

        /** 每段輸出幾個樣本 */
        const val BLOCK = 8192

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
