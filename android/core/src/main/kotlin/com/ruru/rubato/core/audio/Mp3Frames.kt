package com.ruru.rubato.core.audio

import java.io.IOException

/** Finds a frame of an MP3 by the headers of all frames before it: the only way that is right in every file. */
class Mp3Frames private constructor(private val reader: ByteReader, first: Header) {
    val sampleRate: Int = first.sampleRate
    val samplesPerFrame: Int = first.samples
    private val kind = first.kind

    /** Where frame [index] starts, or null when the song is shorter. The frame that only holds the length of the song does not count. */
    fun position(index: Long): Long? = try {
        val walk = reader.fork()
        var left = index
        if (isInfo(walk.fork())) walk.skip(header(walk)!!.bytes.toLong())
        while (true) {
            val header = header(walk)
            if (header?.kind != kind) {
                resync(walk)
            } else if (left-- > 0) {
                walk.skip(header.bytes.toLong())
            } else {
                break
            }
        }
        walk.position
    } catch (_: IOException) {
        null
    }

    private fun isInfo(frame: ByteReader): Boolean {
        val bytes = String(frame.bytes(minOf(INFO_REACH, frame.remaining).toInt()), Charsets.ISO_8859_1)
        return listOf("Xing", "Info", "VBRI").any { it in bytes }
    }

    private fun resync(walk: ByteReader) {
        do walk.skip(1) while (header(walk)?.kind != kind)
    }

    private class Header(val kind: Int, val sampleRate: Int, val samples: Int, val bytes: Int)

    companion object {
        private const val INFO_REACH = 48L
        private const val SYNC_REACH = 65_536
        private val RATES = intArrayOf(44_100, 48_000, 32_000)
        private val KBPS = arrayOf(
            intArrayOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320),
            intArrayOf(8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160),
        )

        /** Null when [source] is something else. */
        fun open(source: ByteSource): Mp3Frames? = try {
            val reader = ByteReader(source)
            reader.skipId3()
            (0 until SYNC_REACH).firstNotNullOfOrNull { _ -> start(reader) ?: run { reader.skip(1); null } }?.let { Mp3Frames(reader, it) }
        } catch (_: IOException) {
            null
        }

        /** The header at [at] when two more of its kind follow. */
        private fun start(at: ByteReader): Header? {
            val first = header(at) ?: return null
            val next = at.fork()
            repeat(2) {
                next.skip((header(next)?.takeIf { it.kind == first.kind } ?: return null).bytes.toLong())
            }
            return first
        }

        /** Reads the header at the position of [at], which stays there. */
        private fun header(at: ByteReader): Header? {
            val bits = at.peek(4)
            val version = (bits ushr 19 and 3).toInt()
            val bitrate = (bits ushr 12 and 15).toInt()
            val rate = (bits ushr 10 and 3).toInt()
            val isLayer3 = bits ushr 21 == 0x7FFL && version != 1 && bits ushr 17 and 3 == 1L
            if (!isLayer3 || bitrate == 0 || bitrate == 15 || rate == 3) return null
            val isFirst = version == 3
            val sampleRate = RATES[rate] shr if (isFirst) 0 else if (version == 2) 1 else 2
            val samples = if (isFirst) 1_152 else 576
            val bytes = samples / 8 * KBPS[if (isFirst) 0 else 1][bitrate - 1] * 1_000 / sampleRate + (bits ushr 9 and 1).toInt()
            return Header((bits ushr 17).toInt() * 4 + rate, sampleRate, samples, bytes)
        }
    }
}
