package com.ruru.rubato.core.audio

import java.io.EOFException
import java.io.IOException

/** The first audio track of an MP4 file. */
class Mp4Track(
    /** The sample entry: `mp4a`, `alac`, or `drms` and `enca` for protected songs. */
    val codec: String,
    /** Length of the track, not of the file: a video can go on after its sound. 0 when the header does not say. */
    val durationMs: Long,
    private val startTicks: Long,
    private val timescale: Long,
    private val entry: ByteReader,
    private val sizes: ByteReader?,
    private val chunks: ByteReader?,
    private val offsets: ByteReader?,
    private val wideOffsets: Boolean,
) {
    val isProtected: Boolean get() = codec == "drms" || codec == "enca"

    /** The frame the edit list starts the song at. */
    fun startFrame(sampleRate: Int): Long = if (timescale <= 0) 0 else (startTicks.toDouble() * sampleRate / timescale).toLong()

    /** The decoder settings an ALAC sample entry holds. */
    fun alacConfig(): AlacConfig {
        val boxes = entry.fork()
        boxes.skip(SOUND_ENTRY_BYTES)
        boxes.boxes { type, body -> if (type == "alac") return AlacConfig(body.apply { skip(4) }) }
        throw IOException("no ALAC settings")
    }

    /** Reads the packets in order from [source]. Returns null at the end, also where a cut-off file stops. */
    inner class Packets(private val source: ByteSource) {
        private val size = required(sizes).fork().apply { skip(4) }
        private val sameSize = size.big(4)
        private var left = size.big(4)
        private val chunk = required(chunks).fork().apply { skip(8) }
        private val offset = required(offsets).fork().apply { skip(8) }
        private var chunkNumber = 0L
        private var perChunk = 0L
        private var nextRun = if (chunk.remaining > 0) chunk.big(4) else Long.MAX_VALUE
        private var leftInChunk = 0L
        private var position = 0L

        fun next(maxBytes: Int): ByteArray? {
            val count = step(maxBytes) ?: return null
            return ByteArray(count).also { source.read(position - count, it, count) }
        }

        /** Passes over the next packet. Returns false at the end. */
        fun skip(maxBytes: Int): Boolean = step(maxBytes) != null

        private fun step(maxBytes: Int): Int? {
            if (left <= 0) return null
            while (leftInChunk == 0L) {
                if (offset.remaining == 0L) return null
                chunkNumber++
                if (chunkNumber == nextRun) {
                    perChunk = chunk.big(4)
                    chunk.skip(4)
                    nextRun = if (chunk.remaining > 0) chunk.big(4) else Long.MAX_VALUE
                }
                leftInChunk = perChunk
                position = offset.big(if (wideOffsets) 8 else 4)
            }
            val count = if (sameSize != 0L) sameSize else size.big(4)
            if (count !in 1..maxBytes) throw IOException("packet of $count bytes")
            if (position < 0 || position > source.size - count) return null
            position += count
            leftInChunk--
            left--
            return count.toInt()
        }
    }

    private fun required(table: ByteReader?) = table ?: throw IOException("sample table is missing")

    companion object {
        private const val SOUND_ENTRY_BYTES = 28L

        fun isMp4(head: ByteArray): Boolean = head.size >= 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp"

        /** Null when the file has no audio track. */
        fun open(source: ByteSource): Mp4Track? {
            ByteReader(source).boxes { type, movie ->
                if (type != "moov") return@boxes
                var movieScale = 0L
                val tracks = mutableListOf<Builder>()
                movie.boxes { inner, body ->
                    when (inner) {
                        "mvhd" -> movieScale = header(body).first
                        "trak" -> tracks += Builder().apply { read(body, 0) }
                    }
                }
                return tracks.firstOrNull { it.handler == "soun" && it.codec != null }?.build(movieScale)
            }
            throw EOFException("no moov")
        }

        /** Timescale and duration of an `mvhd` or `mdhd` box. */
        private fun header(body: ByteReader): Pair<Long, Long> {
            val wide = body.big(4) ushr 24 == 1L
            body.skip(if (wide) 16 else 8)
            val scale = body.big(4)
            val duration = body.big(if (wide) 8 else 4)
            return scale to if (duration == (if (wide) -1L else 0xFFFF_FFFFL)) 0 else duration
        }
    }

    private class Builder {
        var handler = ""
        var codec: String? = null
        private var scale = 0L
        private var duration = 0L
        private var editDuration = 0L
        private var editStart = 0L
        private var entry: ByteReader? = null
        private var sizes: ByteReader? = null
        private var chunks: ByteReader? = null
        private var offsets: ByteReader? = null
        private var wideOffsets = false

        fun read(box: ByteReader, depth: Int): Unit = box.boxes { type, body ->
            when (type) {
                "edts", "mdia", "minf", "stbl" -> if (depth < MAX_DEPTH) read(body, depth + 1)
                "mdhd" -> header(body).let { (s, d) -> scale = s; duration = d }
                "hdlr" -> { body.skip(8); handler = body.text(4) }
                "elst" -> edits(body)
                "stsd" -> { body.skip(8); body.boxes { name, content -> if (codec == null) { codec = name; entry = content.fork() } } }
                "stsz" -> sizes = body.fork()
                "stsc" -> chunks = body.fork()
                "stco", "co64" -> { offsets = body.fork(); wideOffsets = type == "co64" }
            }
        }

        private fun edits(body: ByteReader) {
            val wide = body.big(4) ushr 24 == 1L
            val width = if (wide) 8 else 4
            var isFirst = true
            for (i in 0 until body.big(4)) {
                val length = body.big(width)
                val start = body.big(width)
                body.skip(4)
                if (start == (if (wide) -1L else 0xFFFF_FFFFL)) continue
                editDuration += length
                if (isFirst) editStart = start
                isFirst = false
            }
        }

        fun build(movieScale: Long): Mp4Track {
            val track = milliseconds(duration, scale)
            val edited = milliseconds(editDuration, movieScale)
            return Mp4Track(codec!!, if (edited > 0) edited else track, maxOf(editStart, 0), scale, entry!!, sizes, chunks, offsets, wideOffsets)
        }

        private fun milliseconds(ticks: Long, scale: Long): Long =
            if (scale <= 0 || ticks <= 0) 0 else (ticks.toDouble() / scale * 1000).toLong()

        private companion object {
            const val MAX_DEPTH = 3
        }
    }
}

/** Calls [each] with the type and content of every box. A box that says it is longer than its parent ends there. */
private inline fun ByteReader.boxes(each: (type: String, body: ByteReader) -> Unit) {
    while (remaining >= 8) {
        var size = big(4)
        val type = String(CharArray(4) { byte().toChar() })
        size = when (size) {
            0L -> remaining
            1L -> big(8) - 16
            else -> size - 8
        }
        if (size < 0) throw IOException("damaged box $type")
        each(type, part(minOf(size, remaining)))
    }
}
