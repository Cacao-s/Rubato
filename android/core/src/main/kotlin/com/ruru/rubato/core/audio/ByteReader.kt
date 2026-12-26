package com.ruru.rubato.core.audio

import java.io.EOFException
import java.io.IOException

/** Random access to a song file, which is never read into memory as a whole. */
interface ByteSource {
    val size: Long

    /** Fills [into] from [position], or throws [EOFException]. */
    fun read(position: Long, into: ByteArray, count: Int)
}

/** A cursor over part of a file. Every read is checked against [end], so a damaged file throws an [IOException]. */
class ByteReader private constructor(private val window: Window, start: Long, val end: Long) {
    constructor(source: ByteSource) : this(Window(source), 0, source.size)

    var position = start
        private set

    val remaining: Long get() = end - position

    fun byte(): Int {
        need(1)
        return window.byte(position++)
    }

    fun big(count: Int): Long = (0 until count).fold(0L) { value, _ -> value shl 8 or byte().toLong() }

    /** The number [big] would read, without moving. */
    fun peek(count: Int): Long = big(count).also { position -= count }

    fun text(count: Int): String = String(bytes(count), Charsets.UTF_8)

    fun bytes(count: Int): ByteArray {
        need(count.toLong())
        return ByteArray(count).also {
            window.source.read(position, it, count)
            position += count
        }
    }

    fun skip(count: Long) {
        need(count)
        position += count
    }

    /** Passes over the ID3 tags a song starts with. */
    fun skipId3() {
        while (remaining >= 10 && peek(3) == ID3) {
            skip(6)
            skip((0 until 4).fold(0L) { size, _ -> size shl 7 or (byte().toLong() and 0x7F) })
        }
    }

    /** The next [count] bytes as a reader of their own. */
    fun part(count: Long): ByteReader {
        need(count)
        val part = ByteReader(window, position, position + count)
        position += count
        return part
    }

    /** The same bytes from the start of this reader's rest, with a window of its own: for walking several tables side by side. */
    fun fork(): ByteReader = ByteReader(Window(window.source), position, end)

    private fun need(count: Long) {
        if (count < 0 || count > remaining) throw EOFException("file ends too early")
    }

    private companion object {
        const val ID3 = 0x494433L
    }

    private class Window(val source: ByteSource) {
        private val bytes = ByteArray(4_096)
        private var from = 0L
        private var count = 0

        fun byte(position: Long): Int {
            if (position < from || position >= from + count) {
                count = 0
                val wanted = minOf(bytes.size.toLong(), source.size - position).toInt()
                source.read(position, bytes, wanted)
                from = position
                count = wanted
            }
            return bytes[(position - from).toInt()].toInt() and 0xFF
        }
    }
}
