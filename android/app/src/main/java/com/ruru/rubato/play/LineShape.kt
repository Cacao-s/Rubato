package com.ruru.rubato.play

import android.graphics.Path
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.geometry.legs
import com.ruru.rubato.core.geometry.yAt

/** A line note in screen pixels. Built once per layout, so that a frame makes no objects. */
class LineShape(note: LineNote, sweep: Sweep, layout: PlayLayout) {
    val headX: Float = layout.screenX(note.x)
    val pointsX = FloatArray(note.points.size) { layout.screenX(note.points[it].x) }
    val pointsY = FloatArray(note.points.size) { layout.screenY(sweep.yAt(note.points[it].t)) }
    val segments: List<Path> = note.legs(sweep).map { leg ->
        Path().apply {
            leg.forEachIndexed { i, p ->
                if (i == 0) moveTo(layout.screenX(p.x), layout.screenY(p.y)) else lineTo(layout.screenX(p.x), layout.screenY(p.y))
            }
        }
    }
}
