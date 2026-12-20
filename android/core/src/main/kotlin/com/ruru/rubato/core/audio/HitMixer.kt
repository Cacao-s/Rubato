package com.ruru.rubato.core.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** 一個打擊音效：已經轉成輸出端取樣率的立體聲浮點樣本（-1～1，左右交錯），D-34。 */
class HitSound(
    /** 左右交錯 */
    val samples: FloatArray,
    val sampleRate: Int,
) {
    val frameCount: Int get() = samples.size / 2

    companion object {
        /** 主題音效解碼後（任意取樣率、1 或 2 聲道的 16-bit）轉成輸出端的取樣率（D-25、D-34）。 */
        fun fromPcm16(pcm: ShortArray, channelCount: Int, fromRate: Int, toRate: Int): HitSound {
            require(channelCount >= 1) { "channelCount must be positive" }
            val frames = pcm.size / channelCount
            val stereo = FloatArray(frames * 2)
            for (f in 0 until frames) {
                val left = pcm[f * channelCount] / 32768f
                val right = if (channelCount == 1) left else pcm[f * channelCount + 1] / 32768f
                stereo[f * 2] = left
                stereo[f * 2 + 1] = right
            }
            return HitSound(resampleLinear(stereo, 2, fromRate, toRate), toRate)
        }

        /** 主題素材還沒好之前的預設音：短促、快速衰減的正弦波。 */
        fun click(sampleRate: Int, durationMs: Int = 40, frequencyHz: Double = 1_600.0, gain: Float = 0.6f): HitSound {
            val frames = sampleRate * durationMs / 1_000
            val out = FloatArray(frames * 2)
            val decayPerSecond = 1_000.0 / durationMs * 5
            for (f in 0 until frames) {
                val t = f.toDouble() / sampleRate
                val v = (sin(2 * PI * frequencyHz * t) * exp(-decayPerSecond * t) * gain).toFloat()
                out[f * 2] = v
                out[f * 2 + 1] = v
            }
            return HitSound(out, sampleRate)
        }
    }
}

/** 直線內插重取樣；只給短音效用（音樂分析的重取樣另外寫，D-38）。 */
fun resampleLinear(src: FloatArray, channelCount: Int, fromRate: Int, toRate: Int): FloatArray {
    require(fromRate > 0 && toRate > 0) { "sample rates must be positive" }
    if (fromRate == toRate) return src.copyOf()
    val inFrames = src.size / channelCount
    if (inFrames == 0) return FloatArray(0)
    val outFrames = ((inFrames.toLong() * toRate + fromRate - 1) / fromRate).toInt()
    val out = FloatArray(outFrames * channelCount)
    val step = fromRate.toDouble() / toRate
    for (f in 0 until outFrames) {
        val pos = f * step
        val i = pos.toInt().coerceAtMost(inFrames - 1)
        val j = (i + 1).coerceAtMost(inFrames - 1)
        val t = (pos - i).toFloat()
        for (c in 0 until channelCount) {
            val a = src[i * channelCount + c]
            val b = src[j * channelCount + c]
            out[f * channelCount + c] = a + (b - a) * t
        }
    }
    return out
}

/**
 * 打擊音效的混音（D-34）：觸控執行緒呼叫 [trigger]，寫入執行緒每一批呼叫 [mix]。
 * - 可以同時好幾個（同一時間最多 10 個點，WD-09），超過 [maxVoices] 就換掉播最久的那個。
 * - 沒有音效時輸出靜音，讓低延遲那條一直有資料寫（避開暖機延遲）。
 * - 相加後超過範圍就截掉。
 */
class HitMixer(
    private val maxVoices: Int = 16,
    private val maxPending: Int = 32,
) {
    private val lock = Any()
    private val pendingSounds = arrayOfNulls<HitSound>(maxPending)
    private val pendingGains = FloatArray(maxPending)
    private var pendingCount = 0

    private val voiceSounds = arrayOfNulls<HitSound>(maxVoices)
    private val voicePositions = IntArray(maxVoices)
    private val voiceGains = FloatArray(maxVoices)
    private var voiceCount = 0
    private var mixBuffer = FloatArray(0)

    /** 正在響的音效數；只給寫入執行緒和測試讀。 */
    val activeVoices: Int get() = voiceCount

    /** 下一批開始響。任何執行緒都可以呼叫。 */
    fun trigger(sound: HitSound, gain: Float = 1f) {
        synchronized(lock) {
            if (pendingCount == maxPending) return
            pendingSounds[pendingCount] = sound
            pendingGains[pendingCount] = gain
            pendingCount++
        }
    }

    /** 全部停掉（暫停時）。 */
    fun clear() {
        synchronized(lock) {
            pendingSounds.fill(null)
            pendingCount = 0
        }
        voiceSounds.fill(null)
        voiceCount = 0
    }

    /** 混出 [frames] 個立體聲 frame，寫進 [out]（左右交錯）。 */
    fun mix(out: ShortArray, frames: Int) {
        synchronized(lock) {
            for (i in 0 until pendingCount) {
                startVoice(pendingSounds[i]!!, pendingGains[i])
                pendingSounds[i] = null
            }
            pendingCount = 0
        }
        val samples = frames * 2
        if (voiceCount == 0) {
            out.fill(0, 0, samples)
            return
        }
        if (mixBuffer.size < samples) mixBuffer = FloatArray(samples)
        val buffer = mixBuffer
        buffer.fill(0f, 0, samples)
        var v = 0
        while (v < voiceCount) {
            val sound = voiceSounds[v]!!
            val position = voicePositions[v]
            val gain = voiceGains[v]
            val n = minOf(frames, sound.frameCount - position)
            val src = sound.samples
            val from = position * 2
            for (i in 0 until n * 2) buffer[i] += src[from + i] * gain
            if (position + n >= sound.frameCount) {
                removeVoice(v)
            } else {
                voicePositions[v] = position + n
                v++
            }
        }
        for (i in 0 until samples) out[i] = floatToPcm16(buffer[i])
    }

    private fun startVoice(sound: HitSound, gain: Float) {
        if (voiceCount == maxVoices) {
            var oldest = 0
            for (i in 1 until voiceCount) if (voicePositions[i] > voicePositions[oldest]) oldest = i
            removeVoice(oldest)
        }
        voiceSounds[voiceCount] = sound
        voicePositions[voiceCount] = 0
        voiceGains[voiceCount] = gain
        voiceCount++
    }

    private fun removeVoice(index: Int) {
        val last = voiceCount - 1
        voiceSounds[index] = voiceSounds[last]
        voicePositions[index] = voicePositions[last]
        voiceGains[index] = voiceGains[last]
        voiceSounds[last] = null
        voiceCount = last
    }
}
