package com.ruru.rubato.core.analysis

import java.util.Base64
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * How loud a stretch of a song is over time, small enough to travel with a level.
 * Comparing it with another file tells whether that file is the same song, and how far its beginning is off.
 */
class SongPrint(
    /** Song time of the first level. */
    val startMs: Long,
    /** Unsigned, one every [HOP_MS]. */
    val levels: ByteArray,
) {
    val endMs: Long get() = startMs + levels.size * HOP_MS

    val text: String get() = "$PREFIX;$startMs;${Base64.getEncoder().encodeToString(levels)}"

    fun shifted(offsetMs: Long): SongPrint = SongPrint(startMs + offsetMs, levels)

    override fun equals(other: Any?): Boolean = other is SongPrint && startMs == other.startMs && levels.contentEquals(other.levels)

    override fun hashCode(): Int = 31 * startMs.hashCode() + levels.contentHashCode()

    /**
     * [likeness] is 1 for the same recording, around 0 for unrelated songs.
     * [offsetMs] is how much later the same moment comes in the other file.
     */
    data class Match(val likeness: Double, val offsetMs: Long)

    /** The stretch of the other file to make a print of before calling [match]. */
    fun searchSpan(durationMs: Long): LongRange? {
        val start = max(startMs - REACH_MS, 0)
        val end = min(endMs + REACH_MS, durationMs)
        return if (end - start >= MIN_HOPS * HOP_MS) start until end else null
    }

    /** Finds this print in [other]. Null when they never overlap enough. */
    fun match(other: SongPrint): Match? {
        val mine = detrended(levels)
        val theirs = detrended(other.levels)
        val base = other.startMs - startMs
        val first = ceil((-REACH_MS - base) / HOP_MS.toDouble()).toInt()
        val last = floor((REACH_MS - base) / HOP_MS.toDouble()).toInt()
        val needed = max(MIN_HOPS, mine.size / 2)
        if (first > last) return null

        val mySums = Sums(mine)
        val theirSums = Sums(theirs)
        val likeness = DoubleArray(last - first + 1) { -1.0 }
        var best = -1
        var bestRank = -1.0
        for (lag in first..last) {
            val low = max(0, -lag)
            val high = min(mine.size, theirs.size - lag)
            if (high - low < needed) continue
            var dot = 0f
            for (i in low until high) dot += mine[i] * theirs[i + lag]
            val n = (high - low).toDouble()
            val sumA = mySums.plain[high] - mySums.plain[low]
            val sumB = theirSums.plain[high + lag] - theirSums.plain[low + lag]
            val squareA = mySums.squared[high] - mySums.squared[low]
            val squareB = theirSums.squared[high + lag] - theirSums.squared[low + lag]
            val spread = (squareA - sumA * sumA / n) * (squareB - sumB * sumB / n)
            val value = if (spread > 1e-6) (dot - sumA * sumB / n) / sqrt(spread) else 0.0
            likeness[lag - first] = value
            val rank = value * (0.5 + 0.5 * n / mine.size)
            if (rank > bestRank) {
                best = lag - first
                bestRank = rank
            }
        }
        if (best < 0) return null
        var peak = (best + first).toDouble()
        if (best > 0 && best < likeness.size - 1 && likeness[best - 1] > -1 && likeness[best + 1] > -1) {
            val bend = likeness[best - 1] - 2 * likeness[best] + likeness[best + 1]
            if (bend < 0) peak += (0.5 * (likeness[best - 1] - likeness[best + 1]) / bend).coerceIn(-0.5, 0.5)
        }
        return Match(likeness[best], base + (peak * HOP_MS).roundToLong())
    }

    private class Sums(values: FloatArray) {
        val plain = DoubleArray(values.size + 1)
        val squared = DoubleArray(values.size + 1)

        init {
            for (i in values.indices) {
                plain[i + 1] = plain[i] + values[i]
                squared[i + 1] = squared[i] + values[i].toDouble() * values[i]
            }
        }
    }

    companion object {
        const val HOP_MS = 10L
        const val MAX_MS = 60_000L

        /** How far the beginning of two files of one song may be apart. */
        const val REACH_MS = 15_000L
        const val MAX_TEXT_LENGTH = 20_000

        private const val MIN_HOPS = 500
        private const val HOP_SAMPLES = 2_205
        private const val HOPS_PER_HOP_SAMPLES = 10
        private const val PREFIX = "v1"
        private const val MEAN_REACH = 50
        private const val MAX_START_MS = 1_000_000_000L

        /** The part of a range a print is made of: its middle minute. */
        fun span(startMs: Long, endMs: Long): LongRange {
            val length = min(endMs - startMs, MAX_MS)
            val start = startMs + (endMs - startMs - length) / 2
            return start until start + length
        }

        /** [mono] is at [AnalysisAudio.SAMPLE_RATE]. Null when it is too short, or as good as silent. */
        fun of(mono: FloatArray, startMs: Long): SongPrint? {
            val hops = mono.size * HOPS_PER_HOP_SAMPLES / HOP_SAMPLES
            if (hops < MIN_HOPS) return null
            val levels = ByteArray(hops)
            var previous = mono[0]
            for (hop in 0 until hops) {
                val from = hop * HOP_SAMPLES / HOPS_PER_HOP_SAMPLES
                val to = (hop + 1) * HOP_SAMPLES / HOPS_PER_HOP_SAMPLES
                var energy = 0.0
                for (i in from until to) {
                    val step = (mono[i] - previous).toDouble()
                    previous = mono[i]
                    energy += step * step
                }
                val decibels = 10 * log10(energy / (to - from) + 1e-9)
                levels[hop] = ((decibels + 90) * 2.5).coerceIn(0.0, 255.0).roundToInt().toByte()
            }
            return if (levels.all { it == levels[0] }) null else SongPrint(startMs, levels)
        }

        /** Null when it was not written by a version this one understands. */
        fun parse(text: String): SongPrint? {
            if (text.length > MAX_TEXT_LENGTH) return null
            val parts = text.split(';')
            if (parts.size != 3 || parts[0] != PREFIX) return null
            val start = parts[1].toLongOrNull()?.takeIf { abs(it) <= MAX_START_MS } ?: return null
            val levels = try {
                Base64.getDecoder().decode(parts[2])
            } catch (_: IllegalArgumentException) {
                return null
            }
            return if (levels.size < MIN_HOPS) null else SongPrint(start, levels)
        }

        /** Decibels above the mean of the second around them, so a quieter or equalised copy still matches. */
        private fun detrended(levels: ByteArray): FloatArray {
            val sums = IntArray(levels.size + 1)
            for (i in levels.indices) sums[i + 1] = sums[i] + (levels[i].toInt() and 0xff)
            return FloatArray(levels.size) { i ->
                val low = max(0, i - MEAN_REACH)
                val high = min(levels.size, i + MEAN_REACH + 1)
                ((levels[i].toInt() and 0xff) - (sums[high] - sums[low]).toDouble() / (high - low)).toFloat() * 0.4f
            }
        }
    }
}
