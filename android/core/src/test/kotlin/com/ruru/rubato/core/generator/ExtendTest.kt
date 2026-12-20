package com.ruru.rubato.core.generator

import com.ruru.rubato.core.chart.AnalyzedSpan
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.generator.Fixtures.BEAT
import com.ruru.rubato.core.generator.Fixtures.assertPlayable
import com.ruru.rubato.core.generator.Fixtures.drums
import com.ruru.rubato.core.generator.Fixtures.grid
import com.ruru.rubato.core.generator.Fixtures.note
import com.ruru.rubato.core.generator.Fixtures.onsetsFor
import com.ruru.rubato.core.generator.Fixtures.vocal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/** 改範圍：只產生新加的段落（WD-31、tech-analysis〈改範圍接縫〉） */
class ExtendTest {
    private val melody = (0L until 40_000L step BEAT).mapIndexed { i, t -> note(t, 300, listOf(60, 62, 64, 62, 67)[i % 5]) }
    private val song = AnalysisInput(
        onsets = drums(0, 40_000) + onsetsFor(melody),
        beats = grid(),
        pitchNotes = melody,
        voiceSegments = (0 until 5).map { vocal(it * 8_000L, it * 8_000L + 8_000, vocal = it % 2 == 0) },
    )

    /** 分析新段落時只看那一段（前後多 4 拍），時間從那一段的開頭算起 */
    private fun sliceOf(input: AnalysisInput, fromMs: Long, untilMs: Long, shiftBeatsMs: Long = 0): AnalysisInput {
        val from = (fromMs - 4 * BEAT).coerceAtLeast(0)
        val to = untilMs + 4 * BEAT
        return AnalysisInput(
            onsets = input.onsets.filter { it.timeMs.toLong() in from until to }
                .map { it.copy(timeSec = it.timeSec - from / 1000.0) },
            // from 是小節頭，切出來的第 0 拍照樣是小節頭
            beats = grid(fromMs = 0, untilMs = to - from, shiftMs = shiftBeatsMs),
            pitchNotes = input.pitchNotes.filter { it.startMs.toLong() in from until to }
                .map { it.copy(startMs = it.startMs - from.toInt(), endMs = it.endMs - from.toInt()) },
            voiceSegments = input.voiceSegments.map { it.copy(startMs = it.startMs - from.toInt(), endMs = it.endMs - from.toInt()) },
            audioStartMs = from,
        )
    }

    private fun Chart.auto(): List<Note> = notes.filter { it.source == NoteSource.AUTO }

    @Test
    fun wideningTheEndOnlyAddsNotesInTheNewPart() {
        val old = ChartGenerator.generate(song, 2_000, 16_000).chart
        assertEquals(listOf(TimeSpan(16_000, 26_000)), ChartGenerator.missingSpans(old, 2_000, 26_000))
        val result = ChartGenerator.extend(old, TimeSpan(16_000, 26_000), sliceOf(song, 16_000, 26_000), 2_000, 26_000)
        val chart = result.chart
        assertPlayable(chart, 2_000, 26_000)

        // 原本的點一個都沒動
        assertTrue(chart.notes.containsAll(old.notes))
        val added = chart.notes - old.notes.toSet()
        assertTrue(added.isNotEmpty())
        assertTrue(added.all { it.t in 16_000L until 26_000L })
        // 接縫不擠：新點落在舊點 1 拍以內的丟掉
        for (note in added) assertTrue(old.notes.none { note.t >= it.t - BEAT && note.t <= it.endMs + BEAT })

        // 拍子格線接上舊的，已分析的時段合成一段
        assertTrue(chart.timing.beats.zipWithNext().all { (a, b) -> b - a == BEAT })
        assertTrue(chart.timing.bars.all { chart.timing.beats[it] % 2_000 == 0L })
        assertEquals(listOf(AnalyzedSpan(2_000, 26_000, ChartGenerator.VERSION, GeneratorConfig.VERSION)), chart.analyzed)
        assertEquals(old.sweep, chart.sweep)
        assertEquals(old.density.base + added.count { it.enabled }, chart.density.base)
        assertEquals(old.auto().count { it.enabled } + added.count { it.enabled }, chart.density.base)
    }

    @Test
    fun misalignedNewBeatsContinueTheOldGrid() {
        val old = ChartGenerator.generate(song, 2_000, 16_000).chart
        val shifted = sliceOf(song, 16_000, 26_000, shiftBeatsMs = 60)
        val chart = ChartGenerator.extend(old, TimeSpan(16_000, 26_000), shifted, 2_000, 26_000).chart
        assertPlayable(chart, 2_000, 26_000)
        // 新的拍點差 60 ms 對不上：照舊格線的拍長往後推
        assertTrue(chart.timing.beats.zipWithNext().all { (a, b) -> b - a == BEAT })
        assertTrue(chart.timing.beats.last() >= 26_000 + 3 * BEAT)
    }

    @Test
    fun wideningTheStartKeepsTheOldNotes() {
        val old = ChartGenerator.generate(song, 10_000, 20_000).chart
        assertEquals(listOf(TimeSpan(4_000, 10_000)), ChartGenerator.missingSpans(old, 4_000, 20_000))
        val chart = ChartGenerator.extend(old, TimeSpan(4_000, 10_000), sliceOf(song, 4_000, 10_000), 4_000, 20_000).chart
        assertPlayable(chart, 4_000, 20_000)
        assertTrue(chart.notes.containsAll(old.notes))
        assertTrue((chart.notes - old.notes.toSet()).all { it.t in 4_000L until 10_000L })
        assertTrue(chart.timing.beats.zipWithNext().all { (a, b) -> b - a == BEAT })
        assertEquals(4_000L - 4 * BEAT, chart.timing.beats.first())
        assertTrue(chart.timing.bars.all { chart.timing.beats[it] % 2_000 == 0L })
        assertEquals(1, chart.analyzed.size)
        assertEquals(old.sweep, chart.sweep)
    }

    @Test
    fun manualNotesNearTheSeamStayAndBlockNewOnes() {
        val generated = ChartGenerator.generate(song, 2_000, 16_000).chart
        val manual = TapNote(15_900, 0.5, NoteSource.MANUAL)
        val old = generated.copy(notes = (generated.notes.filter { it.t < 15_000 } + manual).sortedWith(NOTE_ORDER))
        val chart = ChartGenerator.extend(old, TimeSpan(16_000, 26_000), sliceOf(song, 16_000, 26_000), 2_000, 26_000).chart
        assertTrue(manual in chart.notes)
        assertTrue(chart.notes.none { it !== manual && it.source == NoteSource.AUTO && it.t in 16_000L..16_400L })
    }

    @Test
    fun newPartFollowsTheCurrentSlider() {
        val old = DensityAdjuster.apply(ChartGenerator.generate(song, 2_000, 16_000).chart, 0.5)
        val chart = ChartGenerator.extend(old, TimeSpan(16_000, 26_000), sliceOf(song, 16_000, 26_000), 2_000, 26_000).chart
        val added = chart.notes - old.notes.toSet()
        val newBase = chart.density.base - old.density.base
        assertEquals((0.5 * newBase).roundToInt(), added.count { it.enabled })
        assertEquals(0.5, chart.density.value, 0.0)
        assertPlayable(chart, 2_000, 26_000)
    }

    @Test
    fun gapsAreComputedFromTheAnalyzedSpans() {
        val chart = ChartGenerator.generate(song, 10_000, 20_000).chart
        assertEquals(emptyList<TimeSpan>(), ChartGenerator.missingSpans(chart, 12_000, 18_000))
        assertEquals(listOf(TimeSpan(5_000, 10_000), TimeSpan(20_000, 25_000)), ChartGenerator.missingSpans(chart, 5_000, 25_000))
        assertThrows(IllegalArgumentException::class.java) {
            ChartGenerator.extend(chart, TimeSpan(15_000, 25_000), song, 10_000, 25_000)
        }
    }
}
