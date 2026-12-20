package com.ruru.rubato.core.analysis

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/** 測試用的合成訊號（repo 公開，測試音檔一律自己合成）。 */
internal object Synth {
    const val SR = AnalysisAudio.SAMPLE_RATE

    fun silence(sec: Double, sr: Int = SR) = FloatArray((sec * sr).roundToInt())

    fun sine(freq: Double, sec: Double, sr: Int, amp: Double = 0.5): FloatArray =
        FloatArray((sec * sr).roundToInt()) { (amp * sin(2.0 * PI * freq * it / sr)).toFloat() }

    fun whiteNoise(length: Int, amp: Float, seed: Int): FloatArray {
        val r = Random(seed)
        return FloatArray(length) { (r.nextFloat() * 2f - 1f) * amp }
    }

    /** 短促的 click：開頭一下、接 3 ms 衰減的噪音，頻譜很寬。 */
    fun addClick(buf: FloatArray, timeSec: Double, amp: Float = 0.8f, sr: Int = SR, seed: Int = 1) {
        val r = Random(seed + (timeSec * 1000).toInt())
        val start = (timeSec * sr).roundToInt()
        val len = (0.03 * sr).toInt()
        for (i in 0 until len) {
            val idx = start + i
            if (idx !in buf.indices) break
            val env = exp(-i / (0.003 * sr)).toFloat()
            buf[idx] += amp * env * (if (i == 0) 1f else r.nextFloat() * 2f - 1f)
        }
    }

    /** 正弦短音：[attackSec] 的升餘弦起音、[releaseSec] 的收尾。 */
    fun addToneBurst(
        buf: FloatArray,
        freq: Double,
        startSec: Double,
        durSec: Double,
        amp: Double = 0.5,
        attackSec: Double = 0.005,
        releaseSec: Double = 0.02,
        sr: Int = SR,
    ) {
        val start = (startSec * sr).roundToInt()
        val len = (durSec * sr).roundToInt()
        val attack = (attackSec * sr).roundToInt().coerceAtLeast(1)
        val release = (releaseSec * sr).roundToInt().coerceAtLeast(1)
        for (i in 0 until len) {
            val idx = start + i
            if (idx !in buf.indices) break
            val env = when {
                i < attack -> 0.5 - 0.5 * cos(PI * i / attack)
                i > len - release -> 0.5 - 0.5 * cos(PI * (len - i) / release)
                else -> 1.0
            }
            buf[idx] += (amp * env * sin(2.0 * PI * freq * i / sr)).toFloat()
        }
    }

    /** 大鼓：80 Hz 往 45 Hz 掉的正弦，約 150 ms 衰減。 */
    fun addKick(buf: FloatArray, timeSec: Double, amp: Double = 0.8, sr: Int = SR) {
        val start = (timeSec * sr).roundToInt()
        var phase = 0.0
        for (i in 0 until (0.25 * sr).toInt()) {
            val idx = start + i
            if (idx !in buf.indices) break
            val t = i.toDouble() / sr
            val freq = 45.0 + 35.0 * exp(-t / 0.03)
            phase += 2.0 * PI * freq / sr
            val attack = if (i < 0.002 * sr) i / (0.002 * sr) else 1.0
            buf[idx] += (amp * attack * exp(-t / 0.06) * sin(phase)).toFloat()
        }
    }

    /** 小鼓：噪音加 200 Hz，約 80 ms 衰減。 */
    fun addSnare(buf: FloatArray, timeSec: Double, amp: Double = 0.5, sr: Int = SR, seed: Int = 7) {
        val r = Random(seed + (timeSec * 1000).toInt())
        val start = (timeSec * sr).roundToInt()
        for (i in 0 until (0.2 * sr).toInt()) {
            val idx = start + i
            if (idx !in buf.indices) break
            val t = i.toDouble() / sr
            val noise = r.nextDouble() * 2.0 - 1.0
            buf[idx] += (amp * exp(-t / 0.04) * (0.6 * noise + 0.4 * sin(2.0 * PI * 200.0 * t))).toFloat()
        }
    }

    /** hi-hat：一階差分過的噪音（偏高頻），約 20 ms 衰減。 */
    fun addHat(buf: FloatArray, timeSec: Double, amp: Double = 0.3, sr: Int = SR, seed: Int = 11) {
        val r = Random(seed + (timeSec * 1000).toInt())
        val start = (timeSec * sr).roundToInt()
        var prev = 0.0
        for (i in 0 until (0.08 * sr).toInt()) {
            val idx = start + i
            if (idx !in buf.indices) break
            val t = i.toDouble() / sr
            val noise = r.nextDouble() * 2.0 - 1.0
            buf[idx] += (amp * exp(-t / 0.015) * (noise - prev) * 0.5).toFloat()
            prev = noise
        }
    }

    /** 固定 BPM 的 click，從 [startSec] 開始；回傳聲音和每個 click 的時間。 */
    fun clickTrack(bpm: Double, sec: Double, startSec: Double = 0.5, sr: Int = SR): Pair<FloatArray, DoubleArray> {
        val buf = silence(sec, sr)
        val times = generateSequence(startSec) { it + 60.0 / bpm }.takeWhile { it < sec - 0.1 }.toList()
        for (t in times) addClick(buf, t, sr = sr)
        return buf to times.toDoubleArray()
    }

    /**
     * 鼓組：第 1 拍大鼓、第 2、4 拍小鼓、每半拍 hi-hat。[firstBeatInBar] 是第一拍在小節裡的位置（0 是小節頭）。
     * 回傳聲音、每一拍的時間、每一拍是不是小節頭。
     */
    fun drumLoop(
        bpm: Double,
        sec: Double,
        startSec: Double = 0.5,
        firstBeatInBar: Int = 0,
        sr: Int = SR,
    ): Triple<FloatArray, DoubleArray, BooleanArray> {
        val buf = silence(sec, sr)
        val beat = 60.0 / bpm
        val times = generateSequence(startSec) { it + beat }.takeWhile { it < sec - 0.3 }.toList()
        val downbeat = BooleanArray(times.size)
        for ((i, t) in times.withIndex()) {
            val pos = (i + firstBeatInBar) % 4
            downbeat[i] = pos == 0
            when (pos) {
                0 -> addKick(buf, t, sr = sr)
                1, 3 -> addSnare(buf, t, sr = sr)
            }
            addHat(buf, t, sr = sr)
            addHat(buf, t + beat / 2, amp = 0.2, sr = sr)
        }
        return Triple(buf, times.toDoubleArray(), downbeat)
    }

    /** float（−1～1）轉交錯排列的 16-bit 立體聲 PCM。 */
    fun toPcm16Stereo(left: FloatArray, right: FloatArray = left): ShortArray {
        require(left.size == right.size)
        val out = ShortArray(left.size * 2)
        for (i in left.indices) {
            out[2 * i] = toShort(left[i])
            out[2 * i + 1] = toShort(right[i])
        }
        return out
    }

    private fun toShort(v: Float): Short = (v * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
}
