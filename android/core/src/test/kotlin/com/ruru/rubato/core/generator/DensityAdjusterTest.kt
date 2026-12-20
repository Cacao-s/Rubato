package com.ruru.rubato.core.generator

import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.generator.Fixtures.BEAT
import com.ruru.rubato.core.generator.Fixtures.assertPlayable
import com.ruru.rubato.core.generator.Fixtures.drums
import com.ruru.rubato.core.generator.Fixtures.grid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class DensityAdjusterTest {
    private val start = 2_000L
    private val end = 30_000L
    private val generated = ChartGenerator.generate(AnalysisInput(onsets = drums(0, 40_000), beats = grid()), start, end).chart

    /** 玩家手動加的兩個點：放在半拍上、不會和自動的點衝突的位置 */
    private val manual = listOf(
        TapNote(5_250, 0.9, NoteSource.MANUAL),
        TapNote(12_750, 0.1, NoteSource.MANUAL),
    )
    private val edited: Chart = generated.copy(notes = (generated.notes.filter { it.t != 5_250L && it.t != 12_750L } + manual).sortedWith(NOTE_ORDER))

    private fun Chart.autoOn(): List<Note> = notes.filter { it.source == NoteSource.AUTO && it.enabled }

    @Test
    fun manualNotesAreNeverTouched() {
        for (value in listOf(0.5, 0.7, 1.0, 1.6, 2.0)) {
            val adjusted = DensityAdjuster.apply(edited, value)
            assertEquals(manual, adjusted.notes.filter { it.source == NoteSource.MANUAL })
            assertEquals(value, adjusted.density.value, 0.0)
            assertEquals(edited.density.base, adjusted.density.base)
            assertPlayable(adjusted, start, end)
        }
    }

    @Test
    fun backToOneIsExactlyTheGeneratedChart() {
        val down = DensityAdjuster.apply(generated, 0.5)
        val up = DensityAdjuster.apply(down, 2.0)
        assertEquals(generated, DensityAdjuster.apply(up, 1.0))
        assertEquals(generated.autoOn().size, generated.density.base)
    }

    @Test
    fun lowestValueRemovesTheLeastImportantFirst() {
        val base = generated.density.base
        val down = DensityAdjuster.apply(generated, 0.5)
        val on = down.autoOn()
        assertEquals((0.5 * base).roundToInt(), on.size)
        val off = generated.autoOn().filter { kept -> on.none { it.t == kept.t && it.x == kept.x } }
        assertTrue(on.minOf { it.importance!! } >= off.maxOf { it.importance!! })
    }

    @Test
    fun goingDownKeepsOneNoteEveryTwoBeatsUnlessAtTheBottom() {
        // 強度都一樣時，拍位決定重要度：先拿掉非小節頭的點，但每 2 拍至少留 1 個
        val down = DensityAdjuster.apply(generated, 0.6)
        val windows = generated.autoOn().map { (it.t - generated.timing.beats.first()) / (2 * BEAT) }.toSet()
        val kept = down.autoOn().map { (it.t - generated.timing.beats.first()) / (2 * BEAT) }.toSet()
        assertEquals(windows, kept)
        assertTrue(down.autoOn().size >= (0.6 * generated.density.base).roundToInt())
    }

    @Test
    fun goingUpFillsFromThePool() {
        val base = generated.density.base
        val up = DensityAdjuster.apply(generated, 2.0)
        val on = up.autoOn()
        assertTrue(on.size > base)
        assertTrue(on.size <= 2 * base)
        // 原本啟用的點都還在、位置不變
        for (note in generated.autoOn()) assertTrue(on.any { it.t == note.t && it.x == note.x })
    }

    @Test
    fun valueOutsideTheSliderIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { DensityAdjuster.apply(generated, 0.4) }
        assertThrows(IllegalArgumentException::class.java) { DensityAdjuster.apply(generated, 2.1) }
    }
}
