package com.ruru.rubato.core.audio

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.security.MessageDigest
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlacDecoderTest {
    /** SHA-256 of the samples each file was made from; `make_fixtures.sh` beside the files prints them. */
    private val original = mapOf(
        "apple_high24.m4a" to "1df95d17d748bd043614a12087633d95fa61b199a53806d3e02f4b9a356a28c9",
        "apple_mono16.m4a" to "43e7880ca7ef70de143da0e2250ff69acdbaa88f334bceaf3fec93f09e9b58ff",
        "apple_music16.m4a" to "6ecf092a20ad164e393fed6b6eff62ff047c9c04b3cb0997e1fcafaf024fd040",
        "apple_music20.m4a" to "21bd7754b6ebe1c811f0004a0f20f333ae9bfc0b9b2e71d09561089b8e41f7dd",
        "apple_music24.m4a" to "d2f75c855a8f5b0ddd21fc8e0e23bb7d2b1e44dd84f242cfebaed7bc626b6a0c",
        "apple_music32.m4a" to "07053ba8c05e00d4356c4a30e7acb3c871d3b07d821b4a590d526b12cea2f4c8",
        "apple_noise16.m4a" to "f97e1ee33f27a482e1baf2c2e184bc4d6371655b9b4fea745b7f76c9802d47e2",
        "apple_noise24.m4a" to "afc01bc197535d1fd8b97b9970fc3f9bc00b2138916e3d4596ae090e0f563b0d",
        "apple_surround16.m4a" to "6b370d5d7408126717a41f778bb15c95e9901d82b4890ab750917bab877f7d8d",
        "ffmpeg_mono16.m4a" to "43e7880ca7ef70de143da0e2250ff69acdbaa88f334bceaf3fec93f09e9b58ff",
        "ffmpeg_music16.m4a" to "6ecf092a20ad164e393fed6b6eff62ff047c9c04b3cb0997e1fcafaf024fd040",
        "ffmpeg_music24.m4a" to "d2f75c855a8f5b0ddd21fc8e0e23bb7d2b1e44dd84f242cfebaed7bc626b6a0c",
        "ffmpeg_noise16.m4a" to "f97e1ee33f27a482e1baf2c2e184bc4d6371655b9b4fea745b7f76c9802d47e2",
        "ffmpeg_surround16.m4a" to "6b370d5d7408126717a41f778bb15c95e9901d82b4890ab750917bab877f7d8d",
    )

    @Test
    fun everySampleIsWhatWasEncoded() {
        for ((file, expected) in original) assertEquals(file, expected, hash(resource(file)))
    }

    /** `ALAC_SAMPLES=<folder>`: every .m4a there against the .pcm beside it, for whole songs that are too big to keep here. */
    @Test
    fun wholeSongsAreWhatWasEncoded() {
        val folder = File(System.getenv("ALAC_SAMPLES") ?: return)
        val songs = folder.listFiles { file -> file.extension == "m4a" }!!
        assertTrue(songs.isNotEmpty())
        for (song in songs) {
            val began = System.nanoTime()
            val actual = hash(song.readBytes())
            println("${song.name}: ${(System.nanoTime() - began) / 1_000_000} ms")
            assertEquals(song.name, sha256(File(folder, "${song.nameWithoutExtension}.pcm").readBytes()), actual)
        }
    }

    @Test
    fun theSharedFixtureStartsAtTimeZero() {
        val pcm = decode(sharedFixture("44100_alac.m4a"))!!
        assertEquals(44_100, pcm.sampleRate)
        assertEquals(88_200, pcm.frameCount)
        assertEquals(22_050, loudest(pcm, 0, 44_100))
        assertEquals(44_100 + 22_050 + 123, loudest(pcm, 44_100, 88_200))
    }

    @Test
    fun highRatesKeepTheirTime() {
        val pcm = decode(resource("apple_high24.m4a"))!!
        assertEquals(48_000, pcm.sampleRate)
        assertEquals(9_600, pcm.frameCount)
    }

    @Test
    fun aCutOffFileEndsWhereItStops() {
        val whole = resource("ffmpeg_music16.m4a")
        val moov = String(whole, Charsets.ISO_8859_1).indexOf("moov") - 4
        val mdat = String(whole, Charsets.ISO_8859_1).indexOf("mdat") - 4
        assertTrue("the header has to come last in this file", moov > mdat)
        val half = whole.copyOfRange(0, mdat) + whole.copyOfRange(moov, whole.size) + whole.copyOfRange(mdat, moov)
        assertNull("the packets are not where the table says", decode(half.copyOf(whole.size / 8)))
    }

    /** A song can come from anywhere, so a damaged one must end in an [IOException], never in a crash or an endless loop. */
    @Test(timeout = 120_000)
    fun damagedFilesOnlyThrowIOExceptions() {
        val rounds = System.getenv("FUZZ_ROUNDS")?.toInt() ?: 300
        for (file in listOf("ffmpeg_music16.m4a", "apple_music24.m4a", "apple_surround16.m4a", "apple_noise16.m4a")) {
            for (bytes in damaged(resource(file), rounds)) {
                try {
                    decode(bytes)
                } catch (_: IOException) {
                }
            }
        }
    }

    /** The header survives here, so the damage reaches the decoder itself. */
    @Test(timeout = 120_000)
    fun damagedPacketsOnlyThrowIOExceptions() {
        val rounds = System.getenv("FUZZ_ROUNDS")?.toInt() ?: 300
        for (file in listOf("apple_music16.m4a", "apple_music32.m4a", "apple_surround16.m4a")) {
            val source = BytesSource(resource(file))
            val track = Mp4Track.open(source)!!
            val config = track.alacConfig()
            val packet = track.Packets(source).next(config.maxPacketBytes)!!
            for (bytes in damaged(packet, rounds)) {
                try {
                    AlacDecoder(config).decode(bytes)
                } catch (_: IOException) {
                }
            }
        }
    }

    private fun resource(name: String) = javaClass.getResourceAsStream("/alac/$name")!!.use { it.readBytes() }

    private fun decode(bytes: ByteArray): DecodedPcm? {
        val source = BytesSource(bytes)
        val track = Mp4Track.open(source) ?: return null
        val config = track.alacConfig()
        val decoder = AlacDecoder(config)
        val packets = track.Packets(source)
        val intake = PcmIntake(config.sampleRate, config.channelCount, ChannelOrder.ALAC, track.startFrame(config.sampleRate)) { rate, offset ->
            PcmRangeCollector(rate, 0, 3_000_000, offset, ShortBuffer::allocate)
        }
        var isEmpty = true
        while (!intake.isComplete) {
            val packet = packets.next(config.maxPacketBytes) ?: break
            intake.acceptInt(decoder.samples, decoder.decode(packet), config.bitDepth)
            isEmpty = false
        }
        return if (isEmpty) null else intake.finish().finish()
    }

    private fun loudest(pcm: DecodedPcm, from: Int, to: Int) = (from until to).maxBy { abs(pcm.samples.get(it * 2).toInt()) }

    private fun hash(bytes: ByteArray): String {
        val source = BytesSource(bytes)
        val track = Mp4Track.open(source)!!
        assertEquals("alac", track.codec)
        val config = track.alacConfig()
        val decoder = AlacDecoder(config)
        val packets = track.Packets(source)
        val digest = MessageDigest.getInstance("SHA-256")
        val out = ByteBuffer.allocate(decoder.samples.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        while (true) {
            val packet = packets.next(config.maxPacketBytes) ?: break
            val count = decoder.decode(packet) * config.channelCount
            out.clear()
            for (i in 0 until count) if (config.bitDepth == 16) out.putShort(decoder.samples[i].toShort()) else out.putInt(decoder.samples[i])
            digest.update(out.array(), 0, out.position())
        }
        return hex(digest)
    }

    private fun sha256(bytes: ByteArray) = hex(MessageDigest.getInstance("SHA-256").apply { update(bytes) })

    private fun hex(digest: MessageDigest) = digest.digest().joinToString("") { "%02x".format(it) }
}
