package com.ruru.rubato.core.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.roundToInt

/** 歌的時間（微秒）換成第幾個 frame，往下取整。 */
fun usToFrames(us: Long, sampleRate: Int): Long = Math.floorDiv(us * sampleRate, 1_000_000L)

/** 第幾個 frame 換成歌的時間（微秒），往下取整。 */
fun framesToUs(frames: Long, sampleRate: Int): Long = Math.floorDiv(frames * 1_000_000L, sampleRate.toLong())

/** 直接記憶體的 16-bit 緩衝，`AudioTrack` 不用再複製（D-31）。Android 的直接記憶體也算在 App 的 heap 上限裡，5 分鐘約 53 MB。 */
fun allocateDirectShorts(count: Int): ShortBuffer =
    ByteBuffer.allocateDirect(count * 2).order(ByteOrder.nativeOrder()).asShortBuffer()

/** A header that gives any other rate is damaged. */
val SAMPLE_RATES = 4_000..768_000

/**
 * 解碼好的一段歌（D-31）：最高 48 kHz、立體聲、16-bit，左右交錯。分析和播放用同一份（D-38）。
 * 第 0 個 frame 是歌的第 [startFrame] 個 frame（相對 0 點，D-30）。
 */
class DecodedPcm(
    val sampleRate: Int,
    val startFrame: Long,
    /** 左右交錯；position 0，limit ＝ [frameCount] × 2 */
    val samples: ShortBuffer,
    /** 用哪個解碼器解的，自我檢查的修正值以它為鍵（D-30） */
    val decoderName: String? = null,
) {
    val frameCount: Int get() = samples.limit() / CHANNELS
    val endFrame: Long get() = startFrame + frameCount
    val startUs: Long get() = framesToUs(startFrame, sampleRate)
    val endUs: Long get() = framesToUs(endFrame, sampleRate)

    companion object {
        const val CHANNELS = 2
    }
}

/** What a decoder writes into, in the order of the song. */
interface PcmTarget {
    val isComplete: Boolean

    /** 0～1 */
    val progress: Float

    /** How many of the coming frames are not needed. */
    val framesToSkip: Long

    /** The decoder starts, or goes on, this many frames later. */
    fun skip(frames: Long)

    /** Takes interleaved samples from position to limit. Returns true once nothing more is needed. */
    fun acceptPcm16(src: ShortBuffer, channelCount: Int): Boolean

    fun acceptFloat(src: FloatBuffer, channelCount: Int): Boolean
}

/**
 * 從檔頭依序收解碼器的輸出，只留 [startUs, endUs) 這段（D-29）：自己數 frame，不用解碼器給的時間。
 * - [offsetFrames]：解碼器修正值（D-30 自我檢查量到的）。解碼器輸出的第 offsetFrames 個 frame 才是歌的 0 點；
 *   負數代表解碼器多扣了，前面補靜音。
 * - 單聲道複製成左右；超過兩聲道由 [PcmIntake] 先混成立體聲。浮點輸出轉成 16-bit。
 */
class PcmRangeCollector(
    val sampleRate: Int,
    startUs: Long,
    endUs: Long,
    private val offsetFrames: Long = 0,
    allocate: (Int) -> ShortBuffer = ::allocateDirectShorts,
) : PcmTarget {
    val startFrame: Long = usToFrames(startUs, sampleRate)
    val endFrame: Long = usToFrames(endUs, sampleRate)

    private val capacityFrames: Int
    private val out: ShortBuffer
    private var decoderFrame = 0L
    private var written = 0

    init {
        require(sampleRate > 0) { "sampleRate must be positive: $sampleRate" }
        require(endFrame >= startFrame) { "range end before start: $startUs..$endUs" }
        val frames = endFrame - startFrame
        require(frames * DecodedPcm.CHANNELS <= Int.MAX_VALUE) { "range too long: $frames frames" }
        capacityFrames = frames.toInt()
        out = allocate(capacityFrames * DecodedPcm.CHANNELS)
        val leadingSilence = -(startFrame + offsetFrames)
        if (leadingSilence > 0) {
            val n = minOf(leadingSilence, capacityFrames.toLong()).toInt()
            for (i in 0 until n * DecodedPcm.CHANNELS) out.put(i, 0)
            written = n
        }
    }

    override val isComplete: Boolean get() = written >= capacityFrames

    /** 讀取進度 0～1：解碼器輸出到範圍結束的哪裡（S14 的讀取進度）。 */
    override val progress: Float
        get() {
            val target = endFrame + offsetFrames
            if (target <= 0 || isComplete) return 1f
            return (decoderFrame.toFloat() / target).coerceIn(0f, 1f)
        }

    override val framesToSkip: Long get() = (startFrame + offsetFrames + written - decoderFrame).coerceAtLeast(0)

    override fun skip(frames: Long) {
        decoderFrame += frames
    }

    /** 收一批 16-bit 輸出（position～limit，[channelCount] 聲道交錯）；收滿回 true。 */
    override fun acceptPcm16(src: ShortBuffer, channelCount: Int): Boolean =
        accept(src.remaining(), channelCount) { i -> src.get(src.position() + i) }

    /** 收一批浮點輸出（-1～1）；收滿回 true。 */
    override fun acceptFloat(src: FloatBuffer, channelCount: Int): Boolean =
        accept(src.remaining(), channelCount) { i -> floatToPcm16(src.get(src.position() + i)) }

    private inline fun accept(samples: Int, channelCount: Int, read: (Int) -> Short): Boolean {
        require(channelCount >= 1) { "channelCount must be positive: $channelCount" }
        val frames = samples / channelCount
        val nextNeeded = startFrame + offsetFrames + written
        val skip = (nextNeeded - decoderFrame).coerceIn(0L, frames.toLong()).toInt()
        val take = minOf(frames - skip, capacityFrames - written).coerceAtLeast(0)
        for (i in 0 until take) {
            val base = (skip + i) * channelCount
            val left = read(base)
            val right = if (channelCount == 1) left else read(base + 1)
            val o = (written + i) * DecodedPcm.CHANNELS
            out.put(o, left)
            out.put(o + 1, right)
        }
        written += take
        decoderFrame += frames
        return isComplete
    }

    /** 收完（滿了或解碼器結束）：交出實際收到的部分。 */
    fun finish(decoderName: String? = null): DecodedPcm {
        out.position(0)
        out.limit(written * DecodedPcm.CHANNELS)
        return DecodedPcm(sampleRate, startFrame, out, decoderName)
    }
}

/**
 * 依歌的 frame 從 [DecodedPcm] 讀一批左右交錯的樣本，範圍外補靜音：
 * 播放可以從任何位置開始，0 點之前、選的範圍之外都是靜音（D-33「0 點之前播靜音」）。只給一個執行緒用。
 */
class PcmReader(private val pcm: DecodedPcm) {
    private val view: ShortBuffer = pcm.samples.duplicate()

    fun read(firstSongFrame: Long, frames: Int, out: ShortArray) {
        val from = maxOf(firstSongFrame, pcm.startFrame)
        val to = minOf(firstSongFrame + frames, pcm.endFrame)
        if (from >= to) {
            out.fill(0, 0, frames * DecodedPcm.CHANNELS)
            return
        }
        val lead = (from - firstSongFrame).toInt()
        val count = (to - from).toInt()
        if (lead > 0) out.fill(0, 0, lead * DecodedPcm.CHANNELS)
        view.position(((from - pcm.startFrame) * DecodedPcm.CHANNELS).toInt())
        view.get(out, lead * DecodedPcm.CHANNELS, count * DecodedPcm.CHANNELS)
        val tail = lead + count
        if (tail < frames) out.fill(0, tail * DecodedPcm.CHANNELS, frames * DecodedPcm.CHANNELS)
    }
}

fun floatToPcm16(value: Float): Short {
    if (value.isNaN()) return 0
    return (value.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
}
