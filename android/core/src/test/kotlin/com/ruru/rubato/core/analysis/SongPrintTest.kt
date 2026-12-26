package com.ruru.rubato.core.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

class SongPrintTest {
    /** A tune without a steady beat, so no two places of it look alike. */
    private fun tune(seconds: Double, seed: Int): FloatArray {
        val random = Random(seed)
        val out = Synth.whiteNoise((seconds * RATE).toInt(), 0.003f, seed)
        var at = 0.0
        while (at < seconds) {
            val pitch = 110 * 2.0.pow(random.nextInt(36) / 12.0)
            Synth.addToneBurst(out, pitch, at, 0.08 + random.nextDouble() * 0.3, amp = 0.1 + random.nextDouble() * 0.4)
            at += 0.09 + random.nextDouble() * 0.35
        }
        return out
    }

    private fun print(audio: FloatArray, from: Double, to: Double): SongPrint =
        SongPrint.of(audio.copyOfRange((from * RATE).toInt(), minOf((to * RATE).toInt(), audio.size)), (from * 1000).toLong())!!

    /** [song] heard in a file whose beginning is [ms] later (or earlier when negative), quieter and noisier. */
    private fun copy(song: FloatArray, ms: Double): FloatArray {
        val frames = (abs(ms) / 1000 * RATE).roundToInt()
        val moved = if (ms >= 0) FloatArray(frames) + song else song.copyOfRange(frames, song.size)
        val noise = Synth.whiteNoise(moved.size, 0.004f, seed = 99)
        return FloatArray(moved.size) { moved[it] * 0.4f + noise[it] }
    }

    private fun levels(size: Int) = ByteArray(size) { (it % 256).toByte() }

    @Test
    fun findsHowFarTheOtherFileIsOff() {
        val song = tune(seconds = 100.0, seed = 5)
        val mine = print(song, 20.0, 80.0)
        for (laterBy in listOf(0.0, 26.0, 523.0, -3_217.0, 14_900.0, -9_004.0)) {
            val other = copy(song, laterBy)
            val span = mine.searchSpan(other.size * 1000L / RATE)!!
            val match = mine.match(print(other, span.first / 1000.0, (span.last + 1) / 1000.0))!!
            assertTrue("$laterBy: ${match.likeness}", match.likeness > 0.85)
            assertTrue("$laterBy: ${match.offsetMs}", abs(match.offsetMs - laterBy) <= 3)
        }
    }

    @Test
    fun anotherSongIsNotAlike() {
        val mine = print(tune(60.0, 5), 0.0, 60.0)
        for (seed in 6..9) assertTrue(mine.match(print(tune(60.0, seed), 0.0, 60.0))!!.likeness < 0.4)
    }

    /** The end of a looped song is as good a match as its middle; the place that overlaps most wins. */
    @Test
    fun aLoopIsMatchedWhereMostOfItOverlaps() {
        val bar = tune(seconds = 4.0, seed = 3)
        val song = FloatArray(bar.size * 6) { bar[it % bar.size] }
        val match = print(song, 0.0, 24.0).match(print(copy(song, 700.0), 0.0, 24.7))!!
        assertTrue("${match.offsetMs}", abs(match.offsetMs - 700) <= 3)
    }

    @Test
    fun silenceAndShortSoundsHaveNoPrint() {
        assertNull(SongPrint.of(Synth.silence(20.0), 0))
        assertNull(SongPrint.of(Synth.sine(440.0, 2.0, RATE), 0))
    }

    @Test
    fun nothingToCompareWhenTheFileEndsBeforeThePrint() {
        val print = SongPrint(100_000, ByteArray(1_000) { 1 })
        assertNull(print.searchSpan(60_000))
        assertEquals(85_000L until 95_000L, print.searchSpan(95_000))
        assertNull(print.match(SongPrint(0, ByteArray(1_000) { 1 })))
    }

    @Test
    fun theMiddleMinuteOfTheRangeIsUsed() {
        assertEquals(45_000L until 105_000L, SongPrint.span(30_000, 120_000))
        assertEquals(30_000L until 41_000L, SongPrint.span(30_000, 41_000))
    }

    @Test
    fun textRoundTrips() {
        val print = SongPrint(-120, levels(6_000))
        assertTrue(print.text.length <= SongPrint.MAX_TEXT_LENGTH)
        assertEquals(print, SongPrint.parse(print.text))
    }

    @Test
    fun brokenOrTooLongTextIsRefused() {
        val broken = listOf("", "v1", "v2;0;AAAA", "v1;x;AAAA", "v1;0;AAAA", "v1;0;***", "v1;9999999999999;AAAA", "v1;0;AAAA;1")
        for (text in broken + ("v1;0;" + "A".repeat(SongPrint.MAX_TEXT_LENGTH))) assertNull(text.take(30), SongPrint.parse(text))
        val whole = SongPrint(0, levels(600)).text
        assertNotNull(SongPrint.parse(whole))
        assertNull("a later version", SongPrint.parse(whole.replaceFirst("v1", "v2")))
    }

    /**
     * [FROM_IOS] is the print the iOS app makes of the same samples (`scripts/song-print-fixture/run.sh tune` in the docs).
     * A level is rounded from a logarithm of a sum of squares, so the last bit may differ by one step (0.4 dB); more would be another algorithm.
     */
    @Test
    fun readsAndMakesThePrintsOfIos() {
        val theirs = SongPrint.parse(FROM_IOS)!!
        val mine = SongPrint.of(AnalysisAudio.fromPcm16(iosTune(), 2, 44_100), startMs = 4_000)!!
        assertEquals(theirs.startMs, mine.startMs)
        assertEquals(theirs.levels.size, mine.levels.size)
        val steps = theirs.levels.indices.map { abs((theirs.levels[it].toInt() and 0xff) - (mine.levels[it].toInt() and 0xff)) }
        println("print vs iOS: ${steps.count { it > 0 }} of ${steps.size} levels differ, at most ${steps.max()} step")
        assertTrue("${steps.max()}", steps.max() <= 1)
        assertEquals(SongPrint.Match(1.0, 0), mine.match(theirs)!!.let { SongPrint.Match((it.likeness * 1000).roundToInt() / 1000.0, it.offsetMs) })
    }

    /** `tune` of `scripts/song-print-fixture`, sample for sample. */
    private fun iosTune(): ShortArray {
        val rate = 44_100
        val random = Random(5)
        val out = Synth.whiteNoise(12 * rate, 0.003f, seed = 5)
        var at = 0.0
        while (at < 12) {
            val pitch = 110 * 2.0.pow(random.nextInt(36) / 12.0)
            Synth.addToneBurst(out, pitch, at, 0.08 + random.nextDouble() * 0.3, amp = 0.1 + random.nextDouble() * 0.3, sr = rate)
            at += 0.09 + random.nextDouble() * 0.35
        }
        return Synth.toPcm16Stereo(out)
    }

    private companion object {
        const val RATE = AnalysisAudio.SAMPLE_RATE
        const val FROM_IOS =
            "v1;4000;cHR0dHR0dHR0dHR0dHR0dHR0dHSBfYJ/gn2CgICBfoJ/gnt9fXx7fH2PkZORkpGSkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCQkJCOd4aOjY6OjY6OjY6OjpGSkZGSkZGQhoSEhISFhISFhI" +
                "SEhISEhISEhISEhYSEfFyAhYSFhYSFhYSFhYSFhYSFhYSFhISFhISFhISEhoWHhoaGhX9vbG9sb21ubW5ubWp+f35/gH5/gH9/gH9+f4B+f4B/fnlubm1tbm1tb3qDk5SUk5OUlJSTk5KSkpKSkoxu" +
                "oaalpqWmpqWmpaWmpaampqampqampqampqampqampqajjYGAgYCBgYGBgYGBgYGAc1ZUVFNTVHWBgYGBgYGBgoKCgYGBgYGBgYGBgYKCgoKBgYGBfmdVUlZVU1VTVFNnaWhpamppaGlqamloaWpqaW" +
                "hpamppaWlqamN+g4SEg4SEg4SEg4SEg4SEg4SEg4SDgW5UVImOjo6Ojo6Ojo6OjpWWlpaWlpaVlZWVlZKOjo6Ojo6AV1VRbXNzc3Nzc3Jzc3Nzc3Nyc3Nzc3Nzc3N5f3d1dXV1dXV1dZKZmZmZmZmZ" +
                "mZmWgFVVVFN1i4uLi4uLi4uLi4uYnJqZmJiYmJiYmJiYmJiYmJiRbVZSUlRVU1VUU1RVVVZUUlRVUlRSkZmZmZmZmZeFUlJSVlVUVFWRlZSUlZSVlJSVlJWUlJWUo6GjoaOho6Gjn5yGVVVTVVRTVF" +
                "ZSU1NUU1FSVlRTVldSU1VSVVRSUlRRdn+AgH9/gIB/f3+AgH9/dlZUUlVRU1NUU1NUVFZRVFNTUV53eXp5eHh5enl4eHl5aVNSUlRTVVBTVFRUU1NVUlVSVFRVhImIiIiJiYiIiImJgmNTUlVRUVRT" +
                "cnZ2dXZ2dXZ2dnd2dnd2a4SJiYmJiYmJiYFgU1RRVVFUVFRSUlNUUoSUk5OUlJOTlJOTlJOTlJOTlJSTk5STk5STk5STk5STlJWUlZOIenx6fHp7ent6e3p7ent6e3p7ent6e3puUlVTUVJSXnBwcH" +
                "BwcHBwcHBwcHBwcGVTVFNTUlJTU1NTVlRTVFRVVFNafn5+f39+fn+Af35+f39+fn+Af35/h3h0dnV2dHd0d3R2fIZ4eIZ+eIV/dnp6enp7e3t7enp6eoGFhYWEhISEhISCgYCAgX9tamlpZFVUVVVT" +
                "nZ+gn6CfoJ+fn5+gn6CfoKCgoKCTfX19fXx9fX18fH19fXx9fX18fX19fHtsVVVQVVNTVVNVU4yPkI+PkI+PkI+CWVRVU1RTVVNUU1RTVVNUU1V7g4ODg4OEhIODg4OEhIODg4ODhISDin2OioqOf5" +
                "F+joqKil1UV1ZSVFJUVFRSVlRTU1RUVlRUUlJRU1JTV1VUVIGLi4uLi4uLi4uLi4uLi4uLi4uLi4uLi4uLi4uLi5yhoKChoKCfn5+fn5+fn5+fn5+fn5+fn5+fn5RmUlRSUlVUeX18fH18fXx8fXx9" +
                "gImPjoyDc3WFjI+OiX9teGtTVFRSVVRVVFJWU1OChoaFhoaFhoaFhoaFhoaFhoaGhoaGhoaBZlRUU1RTVFVTVlNRVVZTU46hoaGhoaGhoaGh"
    }
}
