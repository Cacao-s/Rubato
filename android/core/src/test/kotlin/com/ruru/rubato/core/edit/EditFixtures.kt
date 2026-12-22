package com.ruru.rubato.core.edit

import com.ruru.rubato.core.chart.AnalyzedSpan
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.Density
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.chart.Timing
import com.ruru.rubato.core.generator.NOTE_ORDER
import com.ruru.rubato.core.geometry.Geometry

/** 120 BPM、一趟 4 拍（2 秒）的譜面，分析過 0～60 秒，範圍 0～30 秒 */
internal object EditFixtures {
    const val BEAT = 500L
    const val RANGE_END = 30_000L

    fun chart(notes: List<Note> = emptyList(), base: Int = notes.count { it.source == com.ruru.rubato.core.chart.NoteSource.AUTO && it.enabled }): Chart {
        val beats = (0L..60_000L step BEAT).toList()
        return Chart(
            geometryVersion = Geometry.VERSION,
            timing = Timing(120.0, false, beats, beats.indices.filter { it % 4 == 0 }),
            sweep = Sweep(2_000, 0, Geometry.Y_TOP, Geometry.Y_BOT, SweepDirection.DOWN),
            density = Density(1.0, base),
            analyzed = listOf(AnalyzedSpan(0, 60_000, "1.0.0", 1)),
            notes = notes.sortedWith(NOTE_ORDER),
        )
    }

    fun state(notes: List<Note> = emptyList(), end: Long = RANGE_END) = EditState(chart(notes), 0, end)

    fun auto(t: Long, x: Double, importance: Double = 0.8, enabled: Boolean = true) =
        TapNote(t, x, com.ruru.rubato.core.chart.NoteSource.AUTO, importance, enabled)
}
