package com.ruru.rubato.core.audio

import java.io.IOException

/** What the platform does not tell about a WebM file: its tags, and how long its sound is. */
class WebmFile private constructor(val title: String?, val artist: String?, val durationMs: Long) {
    private class Track(val number: Long, val type: Long)

    companion object {
        private const val SEGMENT = 0x1853_8067L
        private const val INFO = 0x1549_A966L
        private const val TIMECODE_SCALE = 0x2AD7B1L
        private const val DURATION = 0x4489L
        private const val TITLE = 0x7BA9L
        private const val TRACKS = 0x1654_AE6BL
        private const val TRACK_ENTRY = 0xAEL
        private const val TRACK_NUMBER = 0xD7L
        private const val TRACK_TYPE = 0x83L
        private const val TAGS = 0x1254_C367L
        private const val TAG = 0x7373L
        private const val SIMPLE_TAG = 0x67C8L
        private const val TAG_NAME = 0x45A3L
        private const val TAG_STRING = 0x4487L
        private const val CLUSTER = 0x1F43_B675L
        private const val TIMECODE = 0xE7L
        private const val SIMPLE_BLOCK = 0xA3L
        private const val BLOCK_GROUP = 0xA0L
        private const val BLOCK = 0xA1L

        private const val AUDIO = 2L
        private const val MAX_TEXT = 4_096
        private const val MAX_DURATION_MS = 1e12

        fun isWebm(head: ByteArray): Boolean =
            head.size >= 4 && head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() && head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte()

        fun open(source: ByteSource): WebmFile {
            var scale = 1_000_000L
            var duration: Double? = null
            var infoTitle: String? = null
            val tracks = mutableListOf<Track>()
            val tags = mutableMapOf<String, String>()
            val reader = ByteReader(source)
            var firstCluster: ByteReader? = null
            reader.elements { id, size ->
                if (id == CLUSTER && firstCluster == null) firstCluster = reader.fork()
                if (id == SEGMENT || size == null) return@elements true
                if (size > reader.remaining) return@elements false
                val body = reader.part(size)
                when (id) {
                    INFO -> body.children { inner, content ->
                        when (inner) {
                            TIMECODE_SCALE -> scale = content.unsigned()
                            DURATION -> duration = content.float()
                            TITLE -> infoTitle = content.shortText()
                        }
                    }
                    TRACKS -> body.children { inner, content -> if (inner == TRACK_ENTRY) tracks += track(content) }
                    TAGS -> body.children { inner, content -> if (inner == TAG) tag(content, tags) }
                }
                true
            }
            val track = tracks.firstOrNull { it.type == AUDIO } ?: throw IOException("no audio track")
            val declared = duration?.takeIf { tracks.size == 1 && it > 0 && it < Double.MAX_VALUE }
            val ticks = declared ?: firstCluster?.let { lengthOfBlocks(it, track.number) } ?: 0.0
            val milliseconds = (ticks * scale / 1_000_000).coerceIn(0.0, MAX_DURATION_MS).toLong()
            return WebmFile(tags["TITLE"] ?: infoTitle, tags["ARTIST"], milliseconds)
        }

        private fun track(entry: ByteReader): Track {
            var number = 0L
            var type = 0L
            entry.children { id, content ->
                when (id) {
                    TRACK_NUMBER -> number = content.unsigned()
                    TRACK_TYPE -> type = content.unsigned()
                }
            }
            return Track(number, type)
        }

        private fun tag(tag: ByteReader, into: MutableMap<String, String>) = tag.children { id, content ->
            if (id == SIMPLE_TAG) {
                var name = ""
                var value: String? = null
                content.children { inner, text ->
                    when (inner) {
                        TAG_NAME -> name = text.shortText().orEmpty().uppercase()
                        TAG_STRING -> value = text.shortText()
                    }
                }
                value?.let { into.putIfAbsent(name, it) }
            }
        }

        /** From the first block of the track to its last one; [reader] starts inside the first cluster. */
        private fun lengthOfBlocks(reader: ByteReader, track: Long): Double {
            var clusterTime = 0L
            var first: Long? = null
            var last = 0L
            fun block(body: ByteReader) {
                if (body.vint() != track) return
                val time = clusterTime + body.big(2).toShort()
                if (first == null) first = time
                last = maxOf(last, time)
            }
            reader.elements { id, size ->
                if (id == CLUSTER || id == SEGMENT) return@elements true
                if (size == null || size > reader.remaining) return@elements false
                val body = reader.part(size)
                when (id) {
                    TIMECODE -> clusterTime = body.unsigned()
                    SIMPLE_BLOCK -> block(body)
                    BLOCK_GROUP -> body.children { inner, content -> if (inner == BLOCK) block(content) }
                }
                true
            }
            return last.toDouble() - (first ?: 0)
        }

        /** Calls [each] with the id and size of element after element until it returns false. A null size is an unknown one. */
        private inline fun ByteReader.elements(each: (id: Long, size: Long?) -> Boolean) {
            while (remaining > 0) {
                val (id, size) = element() ?: return
                if (!each(id, size)) return
            }
        }

        /** Null where the file is cut off or damaged. */
        private fun ByteReader.element(): Pair<Long, Long?>? = try {
            val lead = byte()
            val extra = Integer.numberOfLeadingZeros(lead) - 24
            if (extra >= 4) throw IOException("damaged file")
            val id = lead.toLong() shl 8 * extra or big(extra)
            val sizeAt = position
            val size = vint()
            val isUnknown = size == (1L shl 7 * (position - sizeAt).toInt()) - 1
            id to if (isUnknown) null else size
        } catch (_: IOException) {
            null
        }

        private inline fun ByteReader.children(each: (id: Long, body: ByteReader) -> Unit) = elements { id, size ->
            each(id, part(size ?: throw IOException("damaged file")))
            true
        }

        private fun ByteReader.vint(): Long {
            val lead = byte()
            val extra = Integer.numberOfLeadingZeros(lead) - 24
            if (extra >= 8) throw IOException("damaged file")
            return (lead and (0x7F shr extra)).toLong() shl 8 * extra or big(extra)
        }

        private fun ByteReader.unsigned(): Long = big(minOf(remaining, 8).toInt())

        private fun ByteReader.float(): Double? = when (remaining) {
            4L -> Float.fromBits(big(4).toInt()).toDouble()
            8L -> Double.fromBits(big(8))
            else -> null
        }

        private fun ByteReader.shortText(): String? =
            text(minOf(remaining, MAX_TEXT.toLong()).toInt()).substringBefore('\u0000').trim().ifEmpty { null }
    }
}
