package com.ruru.rubato.core.audio

import java.io.EOFException
import java.io.File
import kotlin.random.Random

/** The encoded pulse files both apps are measured with; `make_fixtures.sh` beside them says where the pulses are. */
internal fun sharedFixture(name: String): ByteArray =
    File("../../ios/Packages/RubatoAudio/Tests/RubatoAudioTests/Fixtures", name).readBytes()

internal class BytesSource(private val bytes: ByteArray) : ByteSource {
    override val size: Long get() = bytes.size.toLong()

    override fun read(position: Long, into: ByteArray, count: Int) {
        if (position < 0 || position + count > bytes.size) throw EOFException()
        System.arraycopy(bytes, position.toInt(), into, 0, count)
    }
}

/** Copies of [whole] with a few bytes changed, half of them near the start, some cut short: the same ones every time. */
internal fun damaged(whole: ByteArray, rounds: Int, random: Random = Random(20_261_226)): Sequence<ByteArray> = (0 until rounds).asSequence().map { round ->
    val bytes = whole.copyOf()
    val reach = if (round % 2 == 0) minOf(1_000, bytes.size) else bytes.size
    repeat(1 + round % 8) { bytes[random.nextInt(reach)] = random.nextInt().toByte() }
    if (round % 5 == 0) bytes.copyOf(1 + random.nextInt(bytes.size)) else bytes
}
