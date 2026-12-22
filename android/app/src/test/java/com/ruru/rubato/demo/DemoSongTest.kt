package com.ruru.rubato.demo

import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.ChartValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 內建的示範譜面（F7）讀得懂、合規則；歌和出處都在 */
class DemoSongTest {
    private val assets = File("src/main/assets")

    @Test
    fun bundledChartIsValidForTheDefaultRange() {
        val chart = ChartJson.decode(File(assets, DemoSong.CHART_ASSET).readText())
        assertEquals(emptyList<String>(), ChartValidator.rangeProblems(chart, DemoSong.RANGE_START_MS, DemoSong.RANGE_END_MS))
        val notes = chart.playableNotes(DemoSong.RANGE_START_MS, DemoSong.RANGE_END_MS)
        assertTrue(notes.isNotEmpty())
        assertTrue(ChartStats.maxSimultaneous(notes) <= ChartStats.MAX_SIMULTANEOUS_AUTO)
    }

    @Test
    fun defaultRangeIsTheFirstNinetySecondsOrTheWholeSong() {
        assertEquals(0L, DemoSong.RANGE_START_MS)
        assertEquals(minOf(90_000L, DemoSong.DURATION_MS), DemoSong.RANGE_END_MS)
    }

    @Test
    fun songAndLicenseAreBundled() {
        assertTrue(File(assets, DemoSong.SONG_ASSET).isFile)
        assertTrue(File("../../shared/licenses/demo-song.txt").readText().contains("CC0"))
    }
}
