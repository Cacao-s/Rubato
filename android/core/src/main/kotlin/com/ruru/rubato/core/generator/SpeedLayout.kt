package com.ruru.rubato.core.generator

import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.PlaySpeed

/**
 * The level as it is played when the judgement line runs faster than the level was made for.
 *
 * The line decides how high a note sits, so at another speed the notes land elsewhere and can cover each other.
 * Times and kinds stay the same; only notes that would clash move sideways. Equal input gives an equal layout.
 */
object SpeedLayout {
    fun apply(chart: Chart, speed: PlaySpeed, rangeStartMs: Long, rangeEndMs: Long): Chart {
        if (speed == PlaySpeed.NORMAL) return chart
        val sweep = chart.sweep.copy(speed = speed)
        val placer = Placer(NotePlacement(sweep), PlacementConfig())
        val notes = chart.playableNotes(rangeStartMs, rangeEndMs).sortedWith(NOTE_ORDER).map(placer::settle)
        return chart.copy(sweep = sweep, notes = notes)
    }
}
