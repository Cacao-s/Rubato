package com.ruru.rubato.core.audio

import java.io.IOException

/** AAC without a container (`.aac`). */
object Adts {
    /** Silence encoders put before the song, at the rate of the header. Apple always takes this many off, so both apps do. */
    const val PRIMING_FRAMES = 2_112L

    private val RATES = intArrayOf(96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000, 22_050, 16_000, 12_000, 11_025, 8_000, 7_350)

    /** The sample rate of the first header, or null when the file is something else. */
    fun sampleRate(source: ByteSource): Int? = try {
        val reader = ByteReader(source)
        reader.skipId3()
        val head = reader.bytes(4)
        val isAdts = head[0] == 0xFF.toByte() && head[1].toInt() and 0xF6 == 0xF0
        if (isAdts) RATES.getOrNull(head[2].toInt() ushr 2 and 0xF) else null
    } catch (_: IOException) {
        null
    }
}
