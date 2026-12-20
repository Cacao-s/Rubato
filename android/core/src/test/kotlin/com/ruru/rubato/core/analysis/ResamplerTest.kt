package com.ruru.rubato.core.analysis

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class ResamplerTest {

    private val rates = listOf(8_000, 11_025, 16_000, 22_050, 24_000, 32_000, 44_100, 48_000)

    @Test
    fun outputLengthFollowsRatio() {
        for (rate in rates) {
            val twoSeconds = FloatArray(2 * rate)
            assertEquals("rate $rate", 44_100, Resampler(rate, 22_050).process(twoSeconds).size)
        }
        // ⌈輸入長度 × to ÷ from⌉
        assertEquals(22_051, Resampler(44_100, 22_050).outputLength(44_101))
        assertEquals(1, Resampler(48_000, 22_050).outputLength(1))
        assertEquals(0, Resampler(48_000, 22_050).outputLength(0))
    }

    /** 頻率和振幅都不變：用已知頻率擬合正弦，振幅誤差 < 1%，殘差很小（頻率錯了殘差會很大）。 */
    @Test
    fun keepsSineFrequencyAndAmplitude() {
        for (rate in listOf(44_100, 48_000, 32_000, 16_000)) {
            for (freq in listOf(440.0, 1_000.0, 5_000.0)) {
                if (freq >= rate / 2.0 * 0.8) continue
                val input = Synth.sine(freq, 2.0, rate, amp = 0.5)
                val out = Resampler(rate, 22_050).process(input)
                val (amp, residual) = fitSine(out, freq, 22_050, skip = 2_205)
                assertEquals("rate $rate freq $freq amplitude", 0.5, amp, 0.005)
                assertTrue("rate $rate freq $freq residual $residual", residual < 0.002)
            }
        }
    }

    /** 降頻時，輸出 Nyquist 以上的聲音要被擋掉，不能折回低頻（D-38 不選方案 4 的原因）。 */
    @Test
    fun removesFrequenciesAboveOutputNyquist() {
        for ((rate, freq) in listOf(44_100 to 15_000.0, 48_000 to 14_000.0, 44_100 to 12_500.0)) {
            val out = Resampler(rate, 22_050).process(Synth.sine(freq, 2.0, rate, amp = 0.5))
            val level = rms(out, skip = 2_205) / (0.5 / sqrt(2.0))
            assertTrue("rate $rate freq $freq leaked level $level", level < 1e-3)
        }
    }

    /** 濾波器沒有延遲：輸入 0.5 秒的脈衝，輸出的峰值也在 0.5 秒，而且左右對稱。 */
    @Test
    fun alignsTimeZero() {
        for (rate in listOf(44_100, 48_000, 32_000, 16_000)) {
            val input = FloatArray(rate)
            input[rate / 2] = 1f
            val out = Resampler(rate, 22_050).process(input)
            val peak = out.indices.maxBy { out[it] }
            assertEquals("rate $rate", 11_025, peak)
            assertEquals("rate $rate symmetry", out[peak - 1].toDouble(), out[peak + 1].toDouble(), 1e-6)
        }
    }

    @Test
    fun keepsDcLevel() {
        val out = Resampler(48_000, 22_050).process(FloatArray(48_000) { 0.3f })
        for (i in 1_000 until out.size - 1_000) assertEquals(0.3, out[i].toDouble(), 1e-5)
    }

    @Test
    fun downmixAveragesChannels() {
        val pcm = shortArrayOf(16_384, 16_384, 16_384, -16_384, -32_768, 0, 32_767, 32_767)
        assertArrayEquals(floatArrayOf(0.5f, 0f, -0.5f, 32_767f / 32_768f), AnalysisAudio.downmix(pcm, 2), 1e-6f)
        assertArrayEquals(floatArrayOf(0.5f, -1f), AnalysisAudio.downmix(shortArrayOf(16_384, -32_768), 1), 1e-6f)
    }

    @Test
    fun stereo44100BecomesMono22050() {
        val left = Synth.sine(1_000.0, 1.0, 44_100, amp = 0.4)
        val right = FloatArray(left.size) { -left[it] }
        val cancelled = AnalysisAudio.fromPcm16(Synth.toPcm16Stereo(left, right), 2, 44_100)
        assertEquals(22_050, cancelled.size)
        assertEquals(0.0, rms(cancelled, skip = 0), 1e-4)

        val same = AnalysisAudio.fromPcm16(Synth.toPcm16Stereo(left), 2, 44_100)
        val (amp, residual) = fitSine(same, 1_000.0, 22_050, skip = 2_205)
        assertEquals(0.4, amp, 0.004)
        assertTrue(residual < 0.002)
    }

    /** 直接讀 heap 外的 ShortBuffer（音訊引擎的 DecodedPcm），從 position 讀到 limit，結果和陣列一樣，position 不動。 */
    @Test
    fun readsShortBufferWithoutCopy() {
        val left = Synth.sine(700.0, 1.3, 48_000, amp = 0.3)
        val right = Synth.sine(2_100.0, 1.3, 48_000, amp = 0.2)
        val pcm = Synth.toPcm16Stereo(left, right)
        val direct = java.nio.ByteBuffer.allocateDirect((pcm.size + 6) * 2)
            .order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
        direct.put(shortArrayOf(9_999, -9_999, 1, 2, 3, 4))
        direct.put(pcm)
        direct.position(6)
        direct.limit(6 + pcm.size)
        val fromBuffer = AnalysisAudio.fromPcm16(direct, 2, 48_000)
        assertEquals(6, direct.position())
        assertArrayEquals(AnalysisAudio.fromPcm16(pcm, 2, 48_000), fromBuffer, 0f)
    }

    @Test
    fun at22050OnlyDownmixes() {
        val pcm = Synth.toPcm16Stereo(Synth.sine(300.0, 0.5, 22_050))
        assertArrayEquals(AnalysisAudio.downmix(pcm, 2), AnalysisAudio.fromPcm16(pcm, 2, 22_050), 0f)
    }

    /** 以已知頻率最小平方擬合 a·sin + b·cos，回傳振幅與殘差 RMS（略過頭尾 [skip] 個樣本）。 */
    private fun fitSine(x: FloatArray, freq: Double, sr: Int, skip: Int): Pair<Double, Double> {
        var ss = 0.0
        var sc = 0.0
        var cc = 0.0
        var xs = 0.0
        var xc = 0.0
        for (i in skip until x.size - skip) {
            val s = sin(2.0 * PI * freq * i / sr)
            val c = cos(2.0 * PI * freq * i / sr)
            ss += s * s
            sc += s * c
            cc += c * c
            xs += x[i] * s
            xc += x[i] * c
        }
        val det = ss * cc - sc * sc
        val a = (xs * cc - xc * sc) / det
        val b = (xc * ss - xs * sc) / det
        var res = 0.0
        val n = x.size - 2 * skip
        for (i in skip until x.size - skip) {
            val e = x[i] - a * sin(2.0 * PI * freq * i / sr) - b * cos(2.0 * PI * freq * i / sr)
            res += e * e
        }
        return sqrt(a * a + b * b) to sqrt(res / n)
    }

    private fun rms(x: FloatArray, skip: Int): Double {
        var s = 0.0
        for (i in skip until x.size - skip) s += x[i].toDouble() * x[i]
        return sqrt(s / (x.size - 2 * skip))
    }
}
