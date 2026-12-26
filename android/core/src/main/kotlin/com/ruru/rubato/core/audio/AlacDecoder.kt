package com.ruru.rubato.core.audio

import java.io.IOException

/** The settings in the header of an Apple Lossless track. */
class AlacConfig(settings: ByteReader) {
    /** Frames in every packet but the last. */
    val frameLength: Int = settings.big(4).toInt()
    val bitDepth: Int
    val riceHistoryMult: Int
    val riceInitialHistory: Int
    val riceLimit: Int
    val channelCount: Int
    val sampleRate: Int

    init {
        settings.skip(1)
        bitDepth = settings.byte()
        riceHistoryMult = settings.byte()
        riceInitialHistory = settings.byte()
        riceLimit = settings.byte()
        channelCount = settings.byte()
        settings.skip(10)
        sampleRate = settings.big(4).toInt()
        val isSound = frameLength in 1..MAX_FRAMES && (bitDepth == 16 || bitDepth == 20 || bitDepth == 24 || bitDepth == 32) &&
            channelCount in 1..8 && sampleRate in SAMPLE_RATES && riceLimit in 1..23
        if (!isSound) throw IOException("damaged ALAC settings")
    }

    /** No packet is longer than its samples stored as they are. */
    val maxPacketBytes: Int get() = frameLength * channelCount * 4 + 64 * channelCount

    private companion object {
        const val MAX_FRAMES = 16_384
    }
}

/** Decodes Apple Lossless packets: adaptive Rice codes, a sign-adapted predictor, and mid/side stereo. */
class AlacDecoder(private val config: AlacConfig) {
    /** Interleaved samples of the last packet, [AlacConfig.bitDepth] bits each, channels in [ChannelOrder.ALAC]. */
    val samples = IntArray(config.frameLength * config.channelCount)

    private val first = IntArray(config.frameLength)
    private val second = IntArray(config.frameLength)
    private val residual = IntArray(config.frameLength)
    private val firstFilter = Filter()
    private val secondFilter = Filter()

    /** Returns the number of frames in [samples]; throws an [IOException] for a damaged packet. */
    fun decode(packet: ByteArray): Int {
        val bits = BitReader(packet)
        var frames = 0
        var channel = 0
        while (channel < config.channelCount) {
            when (val tag = bits.read(3)) {
                SINGLE, LOW -> { frames = element(bits, channel, 1); channel++ }
                PAIR -> {
                    if (channel + 2 > config.channelCount) throw damaged("too many channels")
                    frames = element(bits, channel, 2)
                    channel += 2
                }
                DATA -> {
                    bits.skip(4)
                    val aligned = bits.read(1) == 1
                    var count = bits.read(8)
                    if (count == 255) count += bits.read(8)
                    if (aligned) bits.align()
                    bits.skip(count * 8)
                }
                FILL -> {
                    var count = bits.read(4)
                    if (count == 15) count += bits.read(8) - 1
                    bits.skip(count * 8)
                }
                END -> throw damaged("$channel of ${config.channelCount} channels")
                else -> throw damaged("element $tag")
            }
        }
        return frames
    }

    private fun element(bits: BitReader, channel: Int, width: Int): Int {
        bits.skip(4 + 12)
        val isShort = bits.read(1) == 1
        val shift = bits.read(2) * 8
        val isRaw = bits.read(1) == 1
        val frames = if (isShort) bits.read(32) else config.frameLength
        if (frames !in 1..config.frameLength) throw damaged("$frames frames")
        val stride = config.channelCount
        if (isRaw) {
            for (i in 0 until frames) for (c in 0 until width) samples[i * stride + channel + c] = bits.signed(config.bitDepth)
            return frames
        }
        val depth = config.bitDepth - shift + width - 1
        if (depth !in 1..32) throw damaged("$depth bits")
        val mixShift = bits.read(8)
        val mixWeight = bits.read(8).toByte().toInt()
        if (mixShift > 31) throw damaged("mix")
        firstFilter.read(bits)
        if (width == 2) secondFilter.read(bits)
        val low = bits.position
        bits.skip(shift * width * frames)
        readChannel(bits, firstFilter, first, frames, depth)
        if (width == 2) readChannel(bits, secondFilter, second, frames, depth)
        for (i in 0 until frames) {
            var left = first[i]
            var right = 0
            if (width == 2) {
                right = second[i]
                if (mixWeight != 0) {
                    left += right - (mixWeight * right shr mixShift)
                    right = left - right
                }
            }
            if (shift > 0) {
                left = left shl shift or bits.at(low + i * width * shift, shift)
                if (width == 2) right = right shl shift or bits.at(low + (i * width + 1) * shift, shift)
            }
            samples[i * stride + channel] = left
            if (width == 2) samples[i * stride + channel + 1] = right
        }
        return frames
    }

    private fun readChannel(bits: BitReader, filter: Filter, out: IntArray, frames: Int, depth: Int) {
        residuals(bits, frames, depth, config.riceHistoryMult * filter.historyScale / 4)
        if (filter.mode != 0) accumulate(residual, residual, frames, depth)
        filter.apply(residual, out, frames, depth)
    }

    private fun residuals(bits: BitReader, frames: Int, depth: Int, historyMult: Int) {
        var history = config.riceInitialHistory
        val zeroRunMask = (1 shl config.riceLimit) - 1
        var afterZeros = 0
        var i = 0
        while (i < frames) {
            val k = minOf(31 - Integer.numberOfLeadingZeros((history ushr 9) + 3), config.riceLimit)
            val value = bits.rice(k, (1 shl k) - 1, depth)
            val folded = value + afterZeros
            residual[i++] = (folded ushr 1) xor -(folded and 1)
            history = if (value ushr 16 != 0) 0xFFFF else historyMult * folded + history - (historyMult * history ushr 9)
            afterZeros = 0
            if (history < 128 && i < frames) {
                val runBits = Integer.numberOfLeadingZeros(history) - 24 + (history + 16 ushr 6)
                val run = bits.rice(runBits, (1 shl runBits) - 1 and zeroRunMask, 16)
                if (run > frames - i) throw damaged("run of $run")
                residual.fill(0, i, i + run)
                i += run
                if (run < 0xFFFF) afterZeros = 1
                history = 0
            }
        }
    }

    private class Filter {
        var mode = 0
        var historyScale = 0
        private var shift = 0
        private var order = 0
        private val weights = IntArray(31)

        fun read(bits: BitReader) {
            mode = bits.read(4)
            shift = bits.read(4)
            historyScale = bits.read(3)
            order = bits.read(5)
            for (i in 0 until order) weights[i] = bits.signed(16)
        }

        fun apply(residual: IntArray, out: IntArray, frames: Int, depth: Int) {
            val order = order
            if (order == 31) return accumulate(residual, out, frames, depth)
            if (order == 0) {
                System.arraycopy(residual, 0, out, 0, frames)
                return
            }
            accumulate(residual, out, minOf(order + 1, frames), depth)
            val weights = weights
            val shift = shift
            val half = if (shift > 0) 1 shl shift - 1 else 0
            val spare = 32 - depth
            for (i in order + 1 until frames) {
                val base = out[i - order - 1]
                var sum = half
                for (j in 0 until order) sum += weights[j] * (out[i - 1 - j] - base)
                val error = residual[i]
                out[i] = error + base + (sum shr shift) shl spare shr spare
                if (error == 0) continue
                val sign = if (error > 0) 1 else -1
                var left = error
                var j = order - 1
                while (j >= 0 && left * sign > 0) {
                    val slope = base - out[i - 1 - j]
                    val direction = Integer.signum(slope) * sign
                    weights[j] = (weights[j] - direction).toShort().toInt()
                    left -= (order - j) * (direction * slope shr shift)
                    j--
                }
            }
        }
    }

    private class BitReader(packet: ByteArray) {
        private val bytes = packet.copyOf(packet.size + 8)
        private val end = packet.size * 8
        var position = 0
            private set

        private fun peek(at: Int): Int {
            val i = at ushr 3
            val word = (bytes[i].toInt() shl 24) or (bytes[i + 1].toInt() and 0xFF shl 16) or
                (bytes[i + 2].toInt() and 0xFF shl 8) or (bytes[i + 3].toInt() and 0xFF)
            val offset = at and 7
            return if (offset == 0) word else (word shl offset) or (bytes[i + 4].toInt() and 0xFF ushr 8 - offset)
        }

        /** The [count] bits at [at], 1 to 32 of them; the caller has skipped over them already. */
        fun at(at: Int, count: Int): Int = peek(at) ushr 32 - count

        fun read(count: Int): Int {
            val from = position
            skip(count)
            return at(from, count)
        }

        fun signed(count: Int): Int {
            val from = position
            skip(count)
            return peek(from) shr 32 - count
        }

        fun skip(count: Int) {
            if (count < 0 || count > end - position) throw damaged("packet ends too early")
            position += count
        }

        fun align() = skip(-position and 7)

        /** A number of [multiplier]s in unary and the rest in [k] bits, or [wideBits] plain bits after nine ones. */
        fun rice(k: Int, multiplier: Int, wideBits: Int): Int {
            val word = peek(position)
            val ones = Integer.numberOfLeadingZeros(word.inv())
            if (ones >= 9) {
                skip(9)
                return read(wideBits)
            }
            val base = ones * multiplier
            if (k == 1) {
                skip(ones + 1)
                return base
            }
            val rest = word shl ones + 1 ushr 32 - k
            skip(ones + if (rest >= 2) k + 1 else k)
            return if (rest >= 2) base + rest - 1 else base
        }
    }

    private companion object {
        const val SINGLE = 0
        const val PAIR = 1
        const val LOW = 3
        const val DATA = 4
        const val FILL = 6
        const val END = 7

        fun damaged(what: String) = IOException("damaged ALAC packet: $what")

        /** Running sum, kept to [depth] bits. */
        fun accumulate(residual: IntArray, out: IntArray, frames: Int, depth: Int) {
            val spare = 32 - depth
            var last = residual[0]
            out[0] = last
            for (i in 1 until frames) {
                last = residual[i] + last shl spare shr spare
                out[i] = last
            }
        }
    }
}
