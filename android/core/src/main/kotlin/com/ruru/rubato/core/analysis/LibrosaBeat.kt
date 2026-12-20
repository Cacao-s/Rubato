/*
 * 本檔移植自 librosa 1.1.0（https://github.com/librosa/librosa，ISC 授權），D-41：
 *   - librosa/feature/rhythm.py：tempogram()、tempo()
 *   - librosa/core/audio.py：autocorrelate()
 *   - librosa/core/convert.py：tempo_frequencies()
 *   - librosa/beat.py：__beat_tracker()、__normalize_onsets()、__beat_local_score()、__beat_track_dp()、
 *     __trim_beats()、__last_beat()、__dp_backtrack()
 *   - librosa/util/utils.py：localmax()
 * 和原始程式不同的地方：
 *   - tempogram 只算每 stride 格一欄（原本每格一欄），整首平均和每格的速度都用這些欄；
 *   - 數值用 Double 算（原本跟著輸入用 float32）。
 * librosa 的 ISC 授權全文另見 repo 的 shared/licenses/librosa-LICENSE.txt。
 *
 * ISC License
 *
 * Copyright (c) 2013--2026, librosa development team.
 *
 * Permission to use, copy, modify, and/or distribute this software for any
 * purpose with or without fee is hereby granted, provided that the above
 * copyright notice and this permission notice appear in all copies.
 *
 * THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES
 * WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
 * MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR
 * ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
 * WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
 * ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF
 * OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.
 */
package com.ruru.rubato.core.analysis

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 自相關 tempogram（librosa.feature.tempogram，center=True、hann 窗、norm=inf），只算第 0、stride、2·stride… 格。
 *
 * @property columns 每一欄長度 winLength，第 l 個值是延遲 l 格的自相關（已除以該欄的最大絕對值）。
 * @property energy 每一欄正規化之前延遲 0 的值（窗內起音曲線的能量），給呼叫端判斷這一欄可不可信。
 */
internal class Tempogram(
    val winLength: Int,
    val stride: Int,
    val columns: Array<DoubleArray>,
    val energy: DoubleArray,
)

internal object LibrosaBeat {

    fun tempogram(envelope: FloatArray, winLength: Int, stride: Int): Tempogram {
        require(winLength >= 1 && stride >= 1)
        val n = envelope.size
        val pad = winLength / 2
        // np.pad(mode="linear_ramp", end_values=0)：左邊從 0 線性升到第一個值，右邊從最後一個值降到 0
        val padded = DoubleArray(n + 2 * pad)
        val first = if (n > 0) envelope[0].toDouble() else 0.0
        val last = if (n > 0) envelope[n - 1].toDouble() else 0.0
        for (i in 0 until pad) {
            padded[i] = first * i / pad
            padded[pad + n + i] = last * (pad - 1 - i) / pad
        }
        for (i in 0 until n) padded[pad + i] = envelope[i].toDouble()

        // get_window("hann", fftbins=True)：週期性 Hann
        val window = DoubleArray(winLength) { 0.5 - 0.5 * cos(2.0 * PI * it / winLength) }
        var nfft = 1
        while (nfft < 2 * winLength - 1) nfft *= 2
        val fft = Radix2RealFft(max(2, nfft))
        val frame = FloatArray(fft.size)
        val re = FloatArray(fft.size / 2 + 1)
        val im = FloatArray(fft.size / 2 + 1)
        val ac = FloatArray(fft.size)

        val count = (n + stride - 1) / stride
        val columns = Array(count) { DoubleArray(winLength) }
        val energy = DoubleArray(count)
        for (c in 0 until count) {
            val t = c * stride
            frame.fill(0f)
            for (i in 0 until winLength) frame[i] = (padded[t + i] * window[i]).toFloat()
            // autocorrelate()：|rfft|² 再 irfft，取前 winLength 個延遲
            fft.forward(frame, re, im)
            for (k in re.indices) {
                re[k] = re[k] * re[k] + im[k] * im[k]
                im[k] = 0f
            }
            fft.inverse(re, im, ac)
            var peak = 0.0
            for (l in 0 until winLength) peak = max(peak, abs(ac[l].toDouble()))
            energy[c] = ac[0].toDouble()
            // util.normalize(norm=inf)：最大值小於 tiny 的欄不動
            val scale = if (peak < TINY_FLOAT) 1.0 else 1.0 / peak
            val col = columns[c]
            for (l in 0 until winLength) col[l] = ac[l] * scale
        }
        return Tempogram(winLength, stride, columns, energy)
    }

    /** tempo_frequencies()：第 l 格延遲對應的 BPM，l = 0 是無限大。 */
    fun tempoFrequencies(nBins: Int, frameRate: Double): DoubleArray =
        DoubleArray(nBins) { if (it == 0) Double.POSITIVE_INFINITY else 60.0 * frameRate / it }

    /** tempo() 的預設先驗：log2(BPM) 上的高斯；[maxTempo] 以上設為 −∞。 */
    fun logPrior(bpms: DoubleArray, startBpm: Double, stdBpm: Double, maxTempo: Double): DoubleArray {
        val prior = DoubleArray(bpms.size) {
            val z = (log2(bpms[it]) - log2(startBpm)) / stdBpm
            -0.5 * z * z
        }
        // max_idx = argmax(bpms < max_tempo)
        val maxIdx = bpms.indexOfFirst { it < maxTempo }.let { if (it < 0) 0 else it }
        for (i in 0 until maxIdx) prior[i] = Double.NEGATIVE_INFINITY
        return prior
    }

    /** tempo() 的最後一步：argmax(log1p(1e6 · tg) + logprior)，回傳該延遲的 BPM。 */
    fun bestTempo(column: DoubleArray, bpms: DoubleArray, logPrior: DoubleArray): Double {
        var best = Double.NEGATIVE_INFINITY
        var bestIdx = 0
        for (l in column.indices) {
            val score = ln1p(1e6 * column[l]) + logPrior[l]
            if (score > best) {
                best = score
                bestIdx = l
            }
        }
        return bpms[bestIdx]
    }

    /**
     * __beat_tracker()：Ellis 2007 動態規劃。[bpm] 長度 1 是固定速度，長度等於 [envelope] 是每格各自的速度。
     * 回傳拍點所在的格。
     */
    fun beatTrack(envelope: FloatArray, frameRate: Double, bpm: DoubleArray, tightness: Double, trim: Boolean): IntArray {
        require(bpm.isNotEmpty() && bpm.all { it > 0.0 }) { "bpm must be strictly positive" }
        require(tightness > 0.0) { "tightness must be strictly positive" }
        require(bpm.size == 1 || bpm.size == envelope.size) { "bpm size ${bpm.size} != envelope size ${envelope.size}" }
        if (envelope.isEmpty()) return IntArray(0)

        // np.round：四捨六入五成雙，和 Math.rint 一樣
        val framesPerBeat = DoubleArray(bpm.size) { Math.rint(frameRate * 60.0 / bpm[it]) }
        val localScore = beatLocalScore(normalizeOnsets(envelope), framesPerBeat)
        val backlink = IntArray(localScore.size)
        val cumScore = DoubleArray(localScore.size)
        beatTrackDp(localScore, framesPerBeat, tightness, backlink, cumScore)

        val beats = BooleanArray(localScore.size)
        var n = lastBeat(cumScore)
        while (n >= 0) {
            beats[n] = true
            n = backlink[n]
        }
        trimBeats(localScore, beats, trim)
        return beats.indices.filter { beats[it] }.toIntArray()
    }

    /** __normalize_onsets()：除以標準差（ddof=1）。 */
    private fun normalizeOnsets(onsets: FloatArray): DoubleArray {
        val n = onsets.size
        var mean = 0.0
        for (v in onsets) mean += v
        mean /= n
        var ss = 0.0
        for (v in onsets) ss += (v - mean) * (v - mean)
        val std = if (n > 1) sqrt(ss / (n - 1)) else 0.0
        val norm = std + TINY_FLOAT
        return DoubleArray(n) { onsets[it] / norm }
    }

    /** __beat_local_score()：以拍長為寬的高斯窗平滑起音曲線。 */
    private fun beatLocalScore(onsets: DoubleArray, framesPerBeat: DoubleArray): DoubleArray {
        val n = onsets.size
        val out = DoubleArray(n)
        if (framesPerBeat.size == 1) {
            // np.convolve(mode="same")；窗是奇數長、左右對稱，等於以每格為中心加權
            val fpb = framesPerBeat[0]
            val half = fpb.toInt()
            val window = gaussianWindow(fpb)
            for (i in 0 until n) {
                var acc = 0.0
                for (j in window.indices) {
                    val idx = i + half - j
                    if (idx in 0 until n) acc += window[j] * onsets[idx]
                }
                out[i] = acc
            }
        } else {
            val cache = HashMap<Double, DoubleArray>()
            for (i in 0 until n) {
                val fpb = framesPerBeat[i]
                val window = cache.getOrPut(fpb) { gaussianWindow(fpb) }
                val k2 = window.size / 2
                var acc = 0.0
                // 照 librosa 原樣：上界是 i + K//2（不含），所以第 0 格的起音不會算進來
                for (k in max(0, i + k2 - n + 1) until min(i + k2, window.size)) {
                    acc += window[k] * onsets[i + k2 - k]
                }
                out[i] = acc
            }
        }
        return out
    }

    private fun gaussianWindow(fpb: Double): DoubleArray {
        val half = fpb.toInt()
        return DoubleArray(2 * half + 1) {
            val x = (it - half) * 32.0 / fpb
            exp(-0.5 * x * x)
        }
    }

    /** __beat_track_dp()：每格往前找 0.5～2 拍遠的上一拍，分數 ＝ 上一拍累積分數 − tightness ×（log 距離 − log 拍長）²。 */
    private fun beatTrackDp(
        localScore: DoubleArray,
        framesPerBeat: DoubleArray,
        tightness: Double,
        backlink: IntArray,
        cumScore: DoubleArray,
    ) {
        var maxScore = Double.NEGATIVE_INFINITY
        for (v in localScore) maxScore = max(maxScore, v)
        val scoreThresh = 0.01 * maxScore
        var firstBeat = true
        backlink[0] = -1
        cumScore[0] = localScore[0]
        val timeVarying = framesPerBeat.size > 1

        for (i in localScore.indices) {
            val fpb = if (timeVarying) framesPerBeat[i] else framesPerBeat[0]
            val logFpb = ln(fpb)
            var bestScore = Double.NEGATIVE_INFINITY
            var beatLocation = -1
            // range(i - round(fpb / 2), int(i - 2 * fpb - 1), -1)；Python 的 round 也是五成雙
            var loc = i - Math.rint(fpb / 2.0).toInt()
            val stop = (i - 2.0 * fpb - 1.0).toInt()
            while (loc > stop) {
                if (loc < 0) break
                val d = ln((i - loc).toDouble()) - logFpb
                val score = cumScore[loc] - tightness * d * d
                if (score > bestScore) {
                    bestScore = score
                    beatLocation = loc
                }
                loc--
            }
            cumScore[i] = if (beatLocation >= 0) localScore[i] + bestScore else localScore[i]
            if (firstBeat && localScore[i] < scoreThresh) {
                backlink[i] = -1
            } else {
                backlink[i] = beatLocation
                firstBeat = false
            }
        }
    }

    /** __last_beat()：最後一個 ≥ 局部峰值中位數一半的局部峰值。 */
    private fun lastBeat(cumScore: DoubleArray): Int {
        val n = cumScore.size
        val isMax = localMax(cumScore)
        val peaks = cumScore.indices.filter { isMax[it] }.map { cumScore[it] }.sorted()
        val median = when {
            peaks.isEmpty() -> 0.0
            peaks.size % 2 == 1 -> peaks[peaks.size / 2]
            else -> 0.5 * (peaks[peaks.size / 2 - 1] + peaks[peaks.size / 2])
        }
        val threshold = 0.5 * median
        for (i in n - 1 downTo 0) {
            if (isMax[i] && cumScore[i] >= threshold) return i
        }
        return n - 1
    }

    /** util.localmax()：x[i] > x[i−1] 且 x[i] ≥ x[i+1]；第 0 格永遠不是，最後一格只比前一格。 */
    private fun localMax(x: DoubleArray): BooleanArray {
        val n = x.size
        val out = BooleanArray(n)
        for (i in 1 until n - 1) out[i] = x[i] > x[i - 1] && x[i] >= x[i + 1]
        if (n >= 2) out[n - 1] = x[n - 1] > x[n - 2]
        return out
    }

    /** __trim_beats()：去掉開頭、結尾平滑後起音低於門檻（拍點起音 RMS 的一半）的拍。 */
    private fun trimBeats(localScore: DoubleArray, beats: BooleanArray, trim: Boolean) {
        val beatScores = localScore.indices.filter { beats[it] }.map { localScore[it] }.toDoubleArray()
        val threshold = if (trim) {
            val smooth = convolveSame(beatScores, doubleArrayOf(0.0, 0.5, 1.0, 0.5, 0.0))
            var ss = 0.0
            for (v in smooth) ss += v * v
            0.5 * sqrt(ss / smooth.size)
        } else {
            0.0
        }
        val n = localScore.size
        var i = 0
        while (i < n && localScore[i] <= threshold) {
            beats[i] = false
            i++
        }
        i = n - 1
        while (i >= 0 && localScore[i] <= threshold) {
            beats[i] = false
            i--
        }
    }

    /** np.convolve(mode="same")：長度取兩者較長的，置中。 */
    private fun convolveSame(a: DoubleArray, v: DoubleArray): DoubleArray {
        val long = if (a.size >= v.size) a else v
        val short = if (a.size >= v.size) v else a
        if (short.isEmpty()) return DoubleArray(0)
        val full = DoubleArray(long.size + short.size - 1)
        for (i in long.indices) for (j in short.indices) full[i + j] += long[i] * short[j]
        val offset = (short.size - 1) - short.size / 2
        return DoubleArray(long.size) { full[offset + it] }
    }

    /** np.finfo(float32).tiny：起音曲線在 librosa 是 float32 */
    private const val TINY_FLOAT = 1.1754943508222875E-38
}
