package com.ruru.rubato.share

import com.ruru.rubato.core.analysis.SongPrint
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.share.LevelFile
import com.ruru.rubato.core.share.LevelFileCodec
import com.ruru.rubato.core.share.LevelFileException
import com.ruru.rubato.core.share.LevelFileProblem
import com.ruru.rubato.core.share.LevelSong
import com.ruru.rubato.prototype.DemoChart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LevelFileTest {
    private val chart = DemoChart.build()
    private val start = DemoChart.RANGE_START_MS
    private val end = DemoChart.RANGE_END_MS

    private fun level(song: LevelSong = LevelSong("Song A", "Artist A", null, 252_000)) =
        LevelFile("1.0.0", 1_766_313_000_000, song, start, end, chart)

    private fun problemOf(text: String): LevelFileProblem =
        assertThrows(LevelFileException::class.java) { LevelFileCodec.decode(text) }.problem

    private fun edited(change: (MutableMap<String, kotlinx.serialization.json.JsonElement>) -> Unit): String {
        val root = Json.parseToJsonElement(LevelFileCodec.encode(level())) as JsonObject
        val map = root.toMutableMap()
        change(map)
        return JsonObject(map).toString()
    }

    @Test
    fun roundTripKeepsSongRangeAndChart() {
        val decoded = LevelFileCodec.decode(LevelFileCodec.encode(level()).toByteArray(Charsets.UTF_8))
        assertEquals(level().song, decoded.song)
        assertEquals(start, decoded.rangeStartMs)
        assertEquals(end, decoded.rangeEndMs)
        assertEquals(ChartJson.encode(chart), ChartJson.encode(decoded.chart))
        assertEquals("1.0.0", decoded.appVersion)
    }

    @Test
    fun fileNameOnlyWhenTitleIsMissing() {
        val withTitle = LevelFileCodec.decode(LevelFileCodec.encode(level(LevelSong("T", null, "a.mp3", 100_000))))
        assertNull(withTitle.song.fileName)
        val without = LevelFileCodec.decode(LevelFileCodec.encode(level(LevelSong(null, null, "a.mp3", 100_000))))
        assertEquals("a.mp3", without.song.fileName)
        assertNull(without.song.title)
    }

    @Test
    fun doesNotCarryDifficultyBestRecordOrSongLocation() {
        val text = LevelFileCodec.encode(level())
        assertFalse(text.contains("difficulty"))
        assertFalse(text.contains("best"))
        assertFalse(text.contains("content://"))
    }

    @Test
    fun notLevelFiles() {
        assertEquals(LevelFileProblem.NOT_LEVEL, problemOf("hello"))
        assertEquals(LevelFileProblem.NOT_LEVEL, problemOf("[]"))
        assertEquals(LevelFileProblem.NOT_LEVEL, problemOf("{}"))
        assertEquals(LevelFileProblem.NOT_LEVEL, problemOf(edited { it["kind"] = JsonPrimitive("rubato.backup") }))
        assertEquals(LevelFileProblem.NOT_LEVEL, problemOf(edited { it.remove("chart") }))
        assertEquals(LevelFileProblem.NOT_LEVEL, problemOf(edited { it["format"] = JsonPrimitive("1") }))
        assertEquals(LevelFileProblem.NOT_LEVEL, problemOf(edited { it["format"] = JsonPrimitive(0) }))
    }

    @Test
    fun tooLargeFileIsRejectedBeforeParsing() {
        val big = ByteArray(LevelFileCodec.MAX_BYTES + 1) { ' '.code.toByte() }
        assertEquals(LevelFileProblem.NOT_LEVEL, assertThrows(LevelFileException::class.java) { LevelFileCodec.decode(big) }.problem)
    }

    @Test
    fun newerFormatOrChartIsTooNew() {
        assertEquals(LevelFileProblem.TOO_NEW, problemOf(edited { it["format"] = JsonPrimitive(2) }))
        val newerChart = edited {
            val chartObject = it.getValue("chart") as JsonObject
            it["chart"] = JsonObject(chartObject + ("v" to JsonPrimitive(ChartJson.CURRENT_VERSION + 1)))
        }
        assertEquals(LevelFileProblem.TOO_NEW, problemOf(newerChart))
    }

    @Test
    fun badSongOrRange() {
        assertEquals(LevelFileProblem.NOT_LEVEL, problemOf(edited { it["song"] = JsonObject(mapOf("title" to JsonPrimitive("x"), "durationMs" to JsonPrimitive(0))) }))
        assertEquals(
            LevelFileProblem.NOT_LEVEL,
            problemOf(edited { it["song"] = JsonObject(mapOf("title" to JsonPrimitive("x".repeat(501)), "durationMs" to JsonPrimitive(1000))) }),
        )
        assertEquals(
            LevelFileProblem.NOT_LEVEL,
            problemOf(edited { it["range"] = JsonObject(mapOf("startMs" to JsonPrimitive(5000), "endMs" to JsonPrimitive(5000))) }),
        )
        assertEquals(
            LevelFileProblem.NOT_LEVEL,
            problemOf(edited { it["range"] = JsonObject(mapOf("startMs" to JsonPrimitive(0), "endMs" to JsonPrimitive(3000))) }),
        )
        assertEquals(
            LevelFileProblem.NOT_LEVEL,
            problemOf(edited { it["range"] = JsonObject(mapOf("startMs" to JsonPrimitive(0), "endMs" to JsonPrimitive(400_000))) }),
        )
    }

    @Test
    fun rangeWithoutAnyNoteIsRejected() {
        val emptyRange = edited { it["range"] = JsonObject(mapOf("startMs" to JsonPrimitive(1_000_000), "endMs" to JsonPrimitive(1_030_000))) }
        assertEquals(LevelFileProblem.NOT_LEVEL, problemOf(emptyRange))
    }

    @Test
    fun defaultFileNameReplacesIllegalCharacters() {
        assertEquals("Song A.rubato", LevelFileCodec.defaultFileName("Song A"))
        assertEquals("a_b_c_d_e.rubato", LevelFileCodec.defaultFileName("a/b:c*d?e"))
        assertTrue(LevelFileCodec.defaultFileName("").endsWith(".rubato"))
    }

    @Test
    fun theSoundOfTheSongTravelsAlong() {
        val print = SongPrint(4_000, ByteArray(6_000) { (it % 251).toByte() })
        val song = LevelSong("T", null, null, 100_000, print)
        assertEquals(print, LevelFileCodec.decode(LevelFileCodec.encode(level(song))).song.print)
        assertTrue("older apps still read it", LevelFileCodec.encode(level(song)).contains("\"format\":1"))
    }

    @Test
    fun aPrintThatCannotBeReadIsIgnored() {
        for (value in listOf(JsonPrimitive("v9;0;AAAA"), JsonPrimitive(""), JsonPrimitive(3), JsonNull)) {
            val text = edited { root -> root["song"] = JsonObject((root.getValue("song") as JsonObject) + ("print" to value)) }
            val decoded = LevelFileCodec.decode(text)
            assertNull("$value", decoded.song.print)
            assertEquals("Song A", decoded.song.title)
        }
    }

    @Test
    fun aSongOfImpossibleLengthIsNotALevel() {
        val text = LevelFileCodec.encode(level()).replace("252000", "9223372036854775807")
        assertEquals(LevelFileProblem.NOT_LEVEL, problemOf(text))
    }
}
