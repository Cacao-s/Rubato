package com.ruru.rubato.core.analysis

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 實數 FFT 的介面（D-39）。之後要換成別的實作（例如 JTransforms）只換這裡。
 *
 * 定義：X[k] = Σ x[n]·e^(−2πikn/N)，k = 0..N/2；反運算含 1/N，`inverse(forward(x)) == x`。
 */
interface RealFft {
    val size: Int

    /** [input] 長度 [size]；結果寫進 [re]、[im]，長度都是 size/2 + 1。 */
    fun forward(input: FloatArray, re: FloatArray, im: FloatArray)

    /** [forward] 的反運算：[re]、[im] 長度 size/2 + 1，結果寫進 [output]（長度 [size]）。 */
    fun inverse(re: FloatArray, im: FloatArray, output: FloatArray)
}

/**
 * 自己寫的 radix-2 實數 FFT（D-39）：把 N 點實數拆成 N/2 點複數做一次 FFT，再拆回來。
 * 旋轉因子、位元反轉表在建構時算好。內部有工作陣列，同一個實例不要在多個執行緒同時用。
 */
class Radix2RealFft(override val size: Int) : RealFft {
    private val half = size / 2
    private val bitReverse: IntArray
    private val cosHalf: FloatArray
    private val sinHalf: FloatArray
    private val cosFull: FloatArray
    private val sinFull: FloatArray
    private val zr: FloatArray
    private val zi: FloatArray

    init {
        require(size >= 2 && size and (size - 1) == 0) { "size must be a power of two >= 2: $size" }
        bitReverse = IntArray(half)
        val bits = Integer.numberOfTrailingZeros(half)
        for (i in 0 until half) {
            bitReverse[i] = if (bits == 0) 0 else Integer.reverse(i) ushr (32 - bits)
        }
        cosHalf = FloatArray(maxOf(1, half / 2)) { cos(2.0 * PI * it / half).toFloat() }
        sinHalf = FloatArray(maxOf(1, half / 2)) { sin(2.0 * PI * it / half).toFloat() }
        cosFull = FloatArray(half) { cos(2.0 * PI * it / size).toFloat() }
        sinFull = FloatArray(half) { sin(2.0 * PI * it / size).toFloat() }
        zr = FloatArray(half)
        zi = FloatArray(half)
    }

    override fun forward(input: FloatArray, re: FloatArray, im: FloatArray) {
        require(input.size >= size && re.size > half && im.size > half)
        for (n in 0 until half) {
            zr[n] = input[2 * n]
            zi[n] = input[2 * n + 1]
        }
        complexFft(inverse = false)
        re[0] = zr[0] + zi[0]
        im[0] = 0f
        re[half] = zr[0] - zi[0]
        im[half] = 0f
        for (k in 1 until half) {
            val ar = zr[k]
            val ai = zi[k]
            val br = zr[half - k]
            val bi = -zi[half - k]
            val er = 0.5f * (ar + br)
            val ei = 0.5f * (ai + bi)
            // O = (Z[k] − conj(Z[N/2−k])) / 2i
            val or = 0.5f * (ai - bi)
            val oi = -0.5f * (ar - br)
            val c = cosFull[k]
            val s = sinFull[k]
            // X = E + e^(−2πik/N)·O
            re[k] = er + or * c + oi * s
            im[k] = ei + oi * c - or * s
        }
    }

    override fun inverse(re: FloatArray, im: FloatArray, output: FloatArray) {
        require(re.size > half && im.size > half && output.size >= size)
        for (k in 0 until half) {
            val ar = re[k]
            val ai = im[k]
            val br = re[half - k]
            val bi = -im[half - k]
            val er = 0.5f * (ar + br)
            val ei = 0.5f * (ai + bi)
            val dr = 0.5f * (ar - br)
            val di = 0.5f * (ai - bi)
            val c = cosFull[k]
            val s = sinFull[k]
            // O = (X[k] − conj(X[N/2−k])) / (2·e^(−2πik/N))
            val or = dr * c - di * s
            val oi = dr * s + di * c
            // Z = E + i·O
            zr[k] = er - oi
            zi[k] = ei + or
        }
        complexFft(inverse = true)
        val scale = 1f / half
        for (n in 0 until half) {
            output[2 * n] = zr[n] * scale
            output[2 * n + 1] = zi[n] * scale
        }
    }

    /** N/2 點複數 FFT，原地計算；[inverse] 時旋轉方向相反、不除以長度。 */
    private fun complexFft(inverse: Boolean) {
        val n = half
        for (i in 0 until n) {
            val j = bitReverse[i]
            if (j > i) {
                val tr = zr[i]
                zr[i] = zr[j]
                zr[j] = tr
                val ti = zi[i]
                zi[i] = zi[j]
                zi[j] = ti
            }
        }
        val sign = if (inverse) 1f else -1f
        var len = 2
        while (len <= n) {
            val halfLen = len / 2
            val step = n / len
            var start = 0
            while (start < n) {
                for (j in 0 until halfLen) {
                    val wr = cosHalf[j * step]
                    val wi = sign * sinHalf[j * step]
                    val a = start + j
                    val b = a + halfLen
                    val xr = zr[b]
                    val xi = zi[b]
                    val vr = xr * wr - xi * wi
                    val vi = xr * wi + xi * wr
                    val ur = zr[a]
                    val ui = zi[a]
                    zr[a] = ur + vr
                    zi[a] = ui + vi
                    zr[b] = ur - vr
                    zi[b] = ui - vi
                }
                start += len
            }
            len *= 2
        }
    }
}
