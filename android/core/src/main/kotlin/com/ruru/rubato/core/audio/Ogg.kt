package com.ruru.rubato.core.audio

import java.io.IOException

object Ogg {
    /** Where the first page with sound ends, in frames since the song began, or null when the file is something else. */
    fun firstGranule(source: ByteSource): Long? = try {
        val reader = ByteReader(source)
        var granule = 0L
        while (granule <= 0) {
            if (reader.text(4) != "OggS") return null
            reader.skip(2)
            granule = (0 until 8).fold(0L) { value, i -> value or (reader.byte().toLong() shl 8 * i) }
            reader.skip(12)
            reader.skip((0 until reader.byte()).fold(0L) { size, _ -> size + reader.byte() })
        }
        granule
    } catch (_: IOException) {
        null
    }
}
