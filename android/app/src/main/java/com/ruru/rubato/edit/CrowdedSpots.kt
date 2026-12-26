package com.ruru.rubato.edit

import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.TapNote

object CrowdedSpots {
    fun times(notes: List<Note>, limit: Int?): List<Long> {
        if (limit == null || notes.size <= limit) return emptyList()
        val presses = notes.sortedBy { it.t }
        val held = ArrayList<Long>()
        val spots = ArrayList<Long>()
        var index = 0
        while (index < presses.size) {
            val start = presses[index].t
            var end = index
            while (end < presses.size && presses[end].t - start <= ChartStats.SIMULTANEOUS_WINDOW_MS) end++
            val group = presses.subList(index, end)
            held.removeAll { it < start }
            if (group.size + held.size > limit) spots += start
            group.filter { it !is TapNote }.mapTo(held) { it.endMs }
            index = end
        }
        return spots
    }

    fun next(spots: List<Long>, afterMs: Long): Long? = spots.firstOrNull { it > afterMs } ?: spots.firstOrNull()
}
