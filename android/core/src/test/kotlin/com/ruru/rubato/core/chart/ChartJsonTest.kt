package com.ruru.rubato.core.chart

import com.ruru.rubato.core.geometry.Geometry
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartJsonTest {
    /** data-model〈譜面 JSON〉的範例；判定線範圍 0.18～0.82 是改成離邊 15% 之前建的關卡，讀進來照用自己存的 */
    private val example = """
        {
          "v": 1,
          "geo": 1,
          "timing": {
            "bpm": 120.0,
            "variable": false,
            "beats": [28012, 28512, 29012, 29512, 30012, 30512, 31012, 31512, 32012, 32512, 33012],
            "bars": [1, 5, 9]
          },
          "sweep": { "periodMs": 2000, "originMs": 30512, "yTop": 0.18, "yBot": 0.82, "firstDir": "down" },
          "density": { "value": 1.0, "base": 312 },
          "analyzed": [ { "startMs": 30000, "endMs": 120000, "gen": "1.0.0", "cfg": 1 } ],
          "notes": [
            {"t":30512,"k":"tap","x":0.230,"s":"auto","i":0.912,"on":true},
            {"t":30512,"k":"tap","x":0.770,"s":"auto","i":0.880,"on":true},
            {"t":31012,"k":"hold","x":0.500,"d":1000,"s":"auto","i":0.640,"on":true},
            {"t":32012,"k":"line","x":0.300,"p":[[32137,0.330],[32262,0.360],[32387,0.390]],"s":"auto","i":0.700,"on":true},
            {"t":32762,"k":"tap","x":0.610,"s":"auto","i":0.210,"on":false},
            {"t":33012,"k":"tap","x":0.450,"s":"manual","on":true}
          ]
        }
    """.trimIndent()

    @Test
    fun decodesDataModelExample() {
        val chart = ChartJson.decode(example)

        assertEquals(1, chart.geometryVersion)
        assertEquals(Timing(120.0, false, listOf(28012L, 28512, 29012, 29512, 30012, 30512, 31012, 31512, 32012, 32512, 33012), listOf(1, 5, 9)), chart.timing)
        assertEquals(Sweep(2000, 30512, 0.18, 0.82, SweepDirection.DOWN), chart.sweep)
        assertEquals(Density(1.0, 312), chart.density)
        assertEquals(listOf(AnalyzedSpan(30000, 120000, "1.0.0", 1)), chart.analyzed)
        assertEquals(
            listOf(
                TapNote(30512, 0.23, NoteSource.AUTO, 0.912, true),
                TapNote(30512, 0.77, NoteSource.AUTO, 0.88, true),
                HoldNote(31012, 0.5, 1000, NoteSource.AUTO, 0.64, true),
                LineNote(32012, 0.3, listOf(LinePoint(32137, 0.33), LinePoint(32262, 0.36), LinePoint(32387, 0.39)), NoteSource.AUTO, 0.7, true),
                TapNote(32762, 0.61, NoteSource.AUTO, 0.21, false),
                TapNote(33012, 0.45, NoteSource.MANUAL, null, true),
            ),
            chart.notes,
        )
    }

    @Test
    fun roundTripKeepsTheChart() {
        val chart = ChartJson.decode(example)
        assertEquals(chart, ChartJson.decode(ChartJson.encode(chart)))
    }

    @Test
    fun encodesShortFieldNamesAndOmitsAbsentOnes() {
        val text = ChartJson.encode(ChartJson.decode(example))

        assertTrue(text.startsWith("""{"v":1,"geo":1,"timing":{"bpm":120.0,"variable":false,"""))
        assertTrue(text.contains(""""sweep":{"periodMs":2000,"originMs":30512,"yTop":0.18,"yBot":0.82,"firstDir":"down"}"""))
        assertTrue(text.contains("""{"t":33012,"k":"tap","x":0.45,"s":"manual","on":true}"""))
        assertTrue(text.contains("""{"t":31012,"k":"hold","x":0.5,"d":1000,"s":"auto","i":0.64,"on":true}"""))
        assertTrue(text.contains(""""p":[[32137,0.33],[32262,0.36],[32387,0.39]]"""))
    }

    @Test
    fun roundsRatiosToThreeDecimalsAndBpmToOne() {
        val chart = baseChart(
            notes = listOf(
                TapNote(1000, 0.12345, NoteSource.AUTO, 0.98765),
                LineNote(2000, 0.35, listOf(LinePoint(2100, 0.33333)), NoteSource.MANUAL),
            ),
        ).copy(
            timing = Timing(127.46, false, listOf(1000L), emptyList()),
            sweep = Sweep(2000, 0, 0.18049, 0.81951, SweepDirection.UP),
            density = Density(1.26, 10),
        )

        val decoded = ChartJson.decode(ChartJson.encode(chart))

        assertEquals(127.5, decoded.timing.bpm, 0.0)
        assertEquals(0.18, decoded.sweep.yTop, 0.0)
        assertEquals(0.82, decoded.sweep.yBot, 0.0)
        assertEquals(1.3, decoded.density.value, 0.0)
        assertEquals(0.123, decoded.notes[0].x, 0.0)
        assertEquals(0.988, decoded.notes[0].importance!!, 0.0)
        assertEquals(0.333, (decoded.notes[1] as LineNote).points[0].x, 0.0)
    }

    @Test
    fun ignoresUnknownFields() {
        val text = example
            .replace("\"geo\": 1,", "\"geo\": 1, \"future\": {\"a\": 1},")
            .replace("{\"t\":33012,", "{\"z\":9,\"t\":33012,")
        assertEquals(ChartJson.decode(example), ChartJson.decode(text))
    }

    @Test
    fun sortsNotesByTimeThenX() {
        val text = ChartJson.encode(baseChart(notes = emptyList()))
            .replace(
                "\"notes\":[]",
                """"notes":[{"t":3000,"k":"tap","x":0.2,"s":"manual","on":true},{"t":2000,"k":"tap","x":0.9,"s":"manual","on":true},{"t":2000,"k":"tap","x":0.1,"s":"manual","on":true}]""",
            )
        val notes = ChartJson.decode(text).notes
        assertEquals(listOf(2000L to 0.1, 2000L to 0.9, 3000L to 0.2), notes.map { it.t to it.x })
    }

    @Test
    fun rejectsNewerVersions() {
        val newerV = assertThrows(ChartTooNewException::class.java) { ChartJson.decode(example.replace("\"v\": 1", "\"v\": 2")) }
        assertEquals("v", newerV.field)
        assertEquals(2, newerV.found)
        assertEquals(1, newerV.supported)

        val newerGeo = assertThrows(ChartTooNewException::class.java) { ChartJson.decode(example.replace("\"geo\": 1", "\"geo\": 2")) }
        assertEquals("geo", newerGeo.field)
    }

    @Test
    fun rejectsBrokenDocuments() {
        val broken = listOf(
            "not json",
            "[1, 2]",
            example.replace("\"v\": 1,", ""),
            example.replace("\"v\": 1", "\"v\": 0"),
            example.replace("\"v\": 1", "\"v\": \"1\""),
            example.replace("\"firstDir\": \"down\"", "\"firstDir\": \"left\""),
            example.replace("\"periodMs\": 2000", "\"periodMs\": 0"),
            example.replace("\"yTop\": 0.18", "\"yTop\": 0.9"),
            example.replace("\"value\": 1.0", "\"value\": 2.5"),
            example.replace("\"bars\": [1, 5, 9]", "\"bars\": [1, 5, 11]"),
            example.replace("28512, 29012", "29012, 28512"),
            example.replace("\"endMs\": 120000", "\"endMs\": 30000"),
        )
        for (text in broken) {
            assertThrows(text, ChartFormatException::class.java) { ChartJson.decode(text) }
        }
    }

    @Test
    fun rejectsBrokenNotes() {
        val broken = mapOf(
            "unknown kind" to """{"t":40000,"k":"flick","x":0.5,"s":"manual","on":true}""",
            "unknown source" to """{"t":40000,"k":"tap","x":0.5,"s":"ai","on":true}""",
            "hold without d" to """{"t":40000,"k":"hold","x":0.5,"s":"manual","on":true}""",
            "hold d = 0" to """{"t":40000,"k":"hold","x":0.5,"d":0,"s":"manual","on":true}""",
            "line without p" to """{"t":40000,"k":"line","x":0.5,"s":"manual","on":true}""",
            "line with empty p" to """{"t":40000,"k":"line","x":0.5,"p":[],"s":"manual","on":true}""",
            "line p not after t" to """{"t":40000,"k":"line","x":0.5,"p":[[40000,0.4]],"s":"manual","on":true}""",
            "line p not increasing" to """{"t":40000,"k":"line","x":0.5,"p":[[40200,0.4],[40100,0.3]],"s":"manual","on":true}""",
            "line p x out of range" to """{"t":40000,"k":"line","x":0.5,"p":[[40200,1.4]],"s":"manual","on":true}""",
            "line p fractional time" to """{"t":40000,"k":"line","x":0.5,"p":[[40200.5,0.4]],"s":"manual","on":true}""",
            "line p not a pair" to """{"t":40000,"k":"line","x":0.5,"p":[[40200]],"s":"manual","on":true}""",
            "auto without i" to """{"t":40000,"k":"tap","x":0.5,"s":"auto","on":true}""",
            "i out of range" to """{"t":40000,"k":"tap","x":0.5,"s":"auto","i":1.5,"on":true}""",
            "manual off" to """{"t":40000,"k":"tap","x":0.5,"s":"manual","on":false}""",
            "x out of range" to """{"t":40000,"k":"tap","x":1.2,"s":"manual","on":true}""",
            "negative t" to """{"t":-1,"k":"tap","x":0.5,"s":"manual","on":true}""",
            "outside analyzed" to """{"t":130000,"k":"tap","x":0.5,"s":"manual","on":true}""",
            "missing on" to """{"t":40000,"k":"tap","x":0.5,"s":"manual"}""",
        )
        for ((name, note) in broken) {
            val text = example.replace("""{"t":33012,"k":"tap","x":0.450,"s":"manual","on":true}""", note)
            assertThrows(name, ChartFormatException::class.java) { ChartJson.decode(text) }
        }
    }

    @Test
    fun limitsTheNumberOfNotes() {
        fun chartWith(count: Int) = baseChart(
            notes = List(count) { TapNote(1000L + it, 0.5, NoteSource.MANUAL) },
        ).copy(analyzed = listOf(AnalyzedSpan(0, 100_000, "1.0.0", 1)))

        ChartJson.decode(ChartJson.encode(chartWith(ChartValidator.MAX_NOTES)))
        assertThrows(ChartFormatException::class.java) { ChartJson.decode(ChartJson.encode(chartWith(ChartValidator.MAX_NOTES + 1))) }
    }

    @Test
    fun oldVersionsAreUpgradedBeforeDecoding() {
        // 假裝目前是 v2，v1 → v2 把 `judgeLine` 改名成 `sweep`
        val renameSweep = ChartMigrations(2, mapOf(1 to { old: JsonObject ->
            JsonObject(old - "judgeLine" + ("sweep" to old.getValue("judgeLine")))
        }))
        val v1 = example.replace("\"sweep\":", "\"judgeLine\":")

        assertThrows(ChartFormatException::class.java) { ChartJson.decode(v1) }
        assertEquals(ChartJson.decode(example), ChartJson.decode(v1, renameSweep))
    }

    @Test
    fun migrationsRunInOrderAndRewriteV() {
        val steps = ChartMigrations(3, mapOf(
            1 to { old: JsonObject -> JsonObject(old + ("trail" to JsonPrimitive("1"))) },
            2 to { old: JsonObject -> JsonObject(old + ("trail" to JsonPrimitive(old.getValue("trail").jsonPrimitive.content + "2"))) },
        ))

        val upgraded = steps.upgrade(JsonObject(mapOf("v" to JsonPrimitive(1))))
        assertEquals(3, upgraded.getValue("v").jsonPrimitive.int)
        assertEquals("12", upgraded.getValue("trail").jsonPrimitive.content)

        val current = JsonObject(mapOf("v" to JsonPrimitive(3)))
        assertEquals(current, steps.upgrade(current))
        assertThrows(ChartTooNewException::class.java) { steps.upgrade(JsonObject(mapOf("v" to JsonPrimitive(4)))) }
        assertThrows(IllegalArgumentException::class.java) { ChartMigrations(3, mapOf(1 to { old: JsonObject -> old })) }
    }

    @Test
    fun rangeChecks() {
        val chart = ChartJson.decode(example)

        assertEquals(emptyList<String>(), ChartValidator.rangeProblems(chart, 30000, 120000))
        assertFalse(ChartValidator.rangeProblems(chart, 20000, 40000).isEmpty())
        assertFalse(ChartValidator.rangeProblems(chart, 40000, 50000).isEmpty())
        assertFalse(ChartValidator.rangeProblems(chart, 40000, 40000).isEmpty())

        val crowded = chart.copy(notes = List(11) { TapNote(40000, 0.05 + it * 0.09, NoteSource.MANUAL) })
        assertTrue(ChartValidator.rangeProblems(crowded, 30000, 120000).any { it.contains("simultaneous") })
        assertEquals(emptyList<String>(), ChartValidator.rangeProblems(crowded.copy(notes = crowded.notes.take(10)), 30000, 120000))
    }

    @Test
    fun rangeMayCrossAdjacentAnalyzedSpans() {
        val chart = ChartJson.decode(example).copy(
            analyzed = listOf(AnalyzedSpan(30000, 60000, "1.0.0", 1), AnalyzedSpan(60000, 120000, "1.1.0", 1)),
        )
        assertEquals(emptyList<String>(), ChartValidator.rangeProblems(chart, 30000, 90000))
    }

    @Test
    fun playableNotesAreEnabledAndInsideTheRange() {
        val chart = ChartJson.decode(example)

        assertEquals(listOf(30512L, 30512, 31012, 32012, 33012), chart.playableNotes(30000, 120000).map { it.t })
        assertEquals(listOf(30512L, 30512, 31012), chart.playableNotes(30512, 32012).map { it.t })
        assertEquals(8, chart.playableNotes(30000, 120000).unitCount())
    }

    private fun baseChart(notes: List<Note>) = Chart(
        geometryVersion = 1,
        timing = Timing(120.0, false, listOf(0L, 500, 1000), listOf(0)),
        sweep = Sweep(2000, 0, Geometry.Y_TOP, Geometry.Y_BOT, SweepDirection.DOWN),
        density = Density(1.0, notes.size),
        analyzed = listOf(AnalyzedSpan(0, 10_000, "1.0.0", 1)),
        notes = notes,
    )
}
