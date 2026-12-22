package com.ruru.rubato.core.geometry

import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.Sweep
import kotlin.math.abs
import kotlin.math.tan

/**
 * 畫線不能是橫的（F2，使用者 2026-12-22）：每一段（線頭到第一個點、點到點）在畫面上和水平線的夾角要 ≥ [minAngleDeg]。
 * 用畫面上的實際形狀算：y 由時間和判定線決定，x 乘 16/9 換成同一個單位。
 * 回傳第一段太平的是第幾段（0 是線頭到第一個點），都沒問題回傳 -1。
 * 兩個點在畫面上同一個高度（例如跨過轉折點、剛好對稱）算橫的。
 */
fun LineNote.firstFlatSegment(sweep: Sweep, minAngleDeg: Double = Geometry.LINE_MIN_ANGLE_DEG): Int {
    val minTan = tan(Math.toRadians(minAngleDeg))
    var px = x
    var py = sweep.yAt(t)
    for ((index, point) in points.withIndex()) {
        val y = sweep.yAt(point.t)
        val dy = abs(y - py)
        val dx = abs(point.x - px) * Geometry.ASPECT
        if (dy < EPS || dy + EPS < dx * minTan) return index
        px = point.x
        py = y
    }
    return -1
}

private const val EPS = 1e-9
