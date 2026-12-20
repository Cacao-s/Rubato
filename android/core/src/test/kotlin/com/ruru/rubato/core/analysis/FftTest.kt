package com.ruru.rubato.core.analysis

import org.jtransforms.fft.FloatFFT_1D
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

class FftTest {

    private fun signals(size: Int): Map<String, FloatArray> {
        val r = Random(size)
        return mapOf(
            "random" to FloatArray(size) { r.nextFloat() * 2f - 1f },
            "sine" to FloatArray(size) { (0.7 * sin(2.0 * PI * 37.3 * it / size + 0.4)).toFloat() },
            "impulse" to FloatArray(size).also { it[size / 3] = 1f },
            "dc" to FloatArray(size) { 0.25f },
        )
    }

    /** 和 JTransforms 的 realForward 比（D-39：誤差 1e-4，以最大量值為基準）。 */
    @Test
    fun matchesJTransforms() {
        for (size in listOf(4, 16, 1024, 4096)) {
            val fft = Radix2RealFft(size)
            for ((name, x) in signals(size)) {
                val re = FloatArray(size / 2 + 1)
                val im = FloatArray(size / 2 + 1)
                fft.forward(x, re, im)

                // JTransforms 打包格式：a[2k]=Re[k]、a[2k+1]=Im[k]（0<k<N/2）、a[1]=Re[N/2]
                val packed = x.copyOf()
                FloatFFT_1D(size.toLong()).realForward(packed)
                val refRe = FloatArray(size / 2 + 1)
                val refIm = FloatArray(size / 2 + 1)
                refRe[0] = packed[0]
                refRe[size / 2] = packed[1]
                for (k in 1 until size / 2) {
                    refRe[k] = packed[2 * k]
                    refIm[k] = packed[2 * k + 1]
                }
                var peak = 0.0
                for (k in refRe.indices) peak = max(peak, hypot(refRe[k].toDouble(), refIm[k].toDouble()))
                val tol = 1e-4 * max(peak, 1.0)
                for (k in refRe.indices) {
                    assertEquals("$name n=$size re[$k]", refRe[k].toDouble(), re[k].toDouble(), tol)
                    assertEquals("$name n=$size im[$k]", refIm[k].toDouble(), im[k].toDouble(), tol)
                }
            }
        }
    }

    /** 和逐項計算的 DFT 比，確認正負號的定義：X[k] = Σ x[n]·e^(−2πikn/N)。 */
    @Test
    fun matchesNaiveDft() {
        val size = 64
        val fft = Radix2RealFft(size)
        for ((name, x) in signals(size)) {
            val re = FloatArray(size / 2 + 1)
            val im = FloatArray(size / 2 + 1)
            fft.forward(x, re, im)
            for (k in 0..size / 2) {
                var sr = 0.0
                var si = 0.0
                for (n in 0 until size) {
                    val a = 2.0 * PI * k * n / size
                    sr += x[n] * cos(a)
                    si -= x[n] * sin(a)
                }
                assertEquals("$name re[$k]", sr, re[k].toDouble(), 1e-4)
                assertEquals("$name im[$k]", si, im[k].toDouble(), 1e-4)
            }
        }
    }

    @Test
    fun inverseRestoresInput() {
        for (size in listOf(2, 8, 1024, 4096)) {
            val fft = Radix2RealFft(size)
            for ((name, x) in signals(size)) {
                val re = FloatArray(size / 2 + 1)
                val im = FloatArray(size / 2 + 1)
                val y = FloatArray(size)
                fft.forward(x, re, im)
                fft.inverse(re, im, y)
                var worst = 0.0
                for (n in 0 until size) worst = max(worst, abs((x[n] - y[n]).toDouble()))
                assertEquals("$name n=$size", 0.0, worst, 1e-5)
            }
        }
    }

    @Test
    fun rejectsSizeThatIsNotPowerOfTwo() {
        assertThrows(IllegalArgumentException::class.java) { Radix2RealFft(1000) }
        assertThrows(IllegalArgumentException::class.java) { Radix2RealFft(1) }
    }
}
