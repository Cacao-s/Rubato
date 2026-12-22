package com.ruru.rubato.core.generator

import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.TPre
import com.ruru.rubato.core.geometry.directionAt
import com.ruru.rubato.core.geometry.firstFlatSegment
import com.ruru.rubato.core.geometry.yAt
import kotlin.math.abs
import kotlin.math.ceil

/** 擺放檢查不通過的原因；修改畫面的提示對到這幾種（design S8〈手動加點違反規則時〉） */
enum class PlacementProblem {
    /**
     * 要按的地方超出左右邊界（WD-07），或碰到左上角的暫停鍵（使用者 2026-12-22）。
     * 修改畫面直接收進邊界內、從暫停鍵往右推開，不擋
     */
    OUT_OF_BOUNDS,

    /** 畫線有一段太平，和水平線的夾角小於 [Geometry.LINE_MIN_ANGLE_DEG]：「線條要有斜度，不能是橫的」（F2） */
    LINE_TOO_FLAT,

    /** 同一時間的點超過上限（自動 2、手動 10，D-61）：「同一時間最多 10 個點」 */
    TOO_MANY_SIMULTANEOUS,

    /** 要按的地方被別的長按、畫線蓋住（WD-07）：「會被長條擋住，沒有加上」 */
    COVERED_BY_LONG,

    /** 這個長按、畫線會蓋住別的點要按的地方（WD-07）：「會擋住後面的點，沒有加上」 */
    COVERS_OTHERS,

    /** 和別的點疊太多，超過 ε（WD-07）：「和旁邊的點疊太多，沒有加上」 */
    TOO_CLOSE,
}

/** [problem] 是 null 代表可以放；[blockers] 是擋到的點（畫面標紅用） */
data class PlacementCheck(val problem: PlacementProblem?, val blockers: List<Note> = emptyList()) {
    val ok: Boolean get() = problem == null

    companion object {
        val OK = PlacementCheck(null)
    }
}

/**
 * WD-07、WD-09 的硬條件（D-46）：自動產生、整首加減、手動加點共用。
 * - 畫線不能是橫的：每一段和水平線的夾角 ≥ [Geometry.LINE_MIN_ANGLE_DEG]（F2，2026-12-22）。
 * - 邊緣：點擊、長按的頭、畫線的每個點都在 [Geometry.X_MIN]～[Geometry.X_MAX]；長條可以超出畫面。
 * - 暫停鍵：上面這些要按的圓（含按的範圍 [Geometry.PAUSE_CLEARANCE]）不碰到左上角的暫停鍵（使用者 2026-12-22）；長條、連線可以經過。
 * - 遮擋：長條、畫線（含線寬）不能蓋住別的點要按的地方；兩個點在畫面上的時間有重疊才算（出現 → 判定完）。
 * - 點和點：圓心距離 ≥ (r₁ ＋ r₂) × (1 − ε)，可以疊一點。
 * - 同時：每個按下的時刻，30 ms 內的按下加上還按著的長按、畫線，不超過上限。
 *   這個算法比 [ChartStats.maxSimultaneous]（從第一個按下分組）嚴一點，所以這裡過了，那邊一定過。
 * 距離一律換成高度單位（x 乘 16/9，D-13）。
 */
class NotePlacement(
    val sweep: Sweep,
    val tPre: TPre = Geometry.DEFAULT_T_PRE,
) {
    private val leadMs = tPre.passes * sweep.periodMs
    private val speedPerMs = (sweep.yBot - sweep.yTop) / sweep.periodMs

    /**
     * 把 [note] 放進 [others]（譜面上啟用中的點，不含 [note] 自己）行不行。
     * 問題有好幾種時，照 [PlacementProblem] 的順序回報第一種，[PlacementCheck.blockers] 是造成這種問題的點。
     */
    fun check(
        note: Note,
        others: Collection<Note>,
        maxSimultaneous: Int = ChartStats.MAX_SIMULTANEOUS_MANUAL,
    ): PlacementCheck {
        if (!inBounds(note)) return PlacementCheck(PlacementProblem.OUT_OF_BOUNDS)
        if (isTooFlat(note)) return PlacementCheck(PlacementProblem.LINE_TOO_FLAT)
        simultaneousBlockers(note, others, maxSimultaneous)?.let {
            return PlacementCheck(PlacementProblem.TOO_MANY_SIMULTANEOUS, it)
        }
        val shape = shapeOf(note)
        var worst: PlacementProblem? = null
        val blockers = ArrayList<Note>()
        for (other in others) {
            val problem = conflict(shape, shapeOf(other)) ?: continue
            when {
                worst == null || problem.ordinal < worst.ordinal -> {
                    worst = problem
                    blockers.clear()
                    blockers += other
                }
                problem == worst -> blockers += other
            }
        }
        return if (worst == null) PlacementCheck.OK else PlacementCheck(worst, blockers)
    }

    /** 要按的地方都在左右邊界內、也不碰到暫停鍵（長條、連線不算） */
    fun inBounds(note: Note): Boolean {
        if (!inRange(note.x) || underPause(note.x, note.t)) return false
        return note !is LineNote || note.points.all { inRange(it.x) && !underPause(it.x, it.t) }
    }

    private fun underPause(x: Double, t: Long): Boolean = Geometry.touchesPause(x, sweep.yAt(t))

    /**
     * 修改畫面：碰到暫停鍵的點擊、長按的頭、畫線的每個點，各自往右推到剛好不碰（design S8，和超出左右邊界一樣直接收好，不擋）。
     * 推過的 x 取到 3 位小數時無條件進位，存檔後還是不碰。沒碰到的原樣回傳。
     */
    @Suppress("UNCHECKED_CAST")
    fun <T : Note> clearOfPause(note: T): T {
        val x = pushedX(note.x, note.t)
        val cleared: Note = when (note) {
            is TapNote -> if (x == note.x) note else note.copy(x = x)
            is HoldNote -> if (x == note.x) note else note.copy(x = x)
            is LineNote -> {
                val points = note.points.map { point -> pushedX(point.x, point.t).let { if (it == point.x) point else point.copy(x = it) } }
                if (x == note.x && points == note.points) note else note.copy(x = x, points = points)
            }
        }
        return cleared as T
    }

    private fun pushedX(x: Double, t: Long): Double {
        val min = Geometry.pauseClearX(sweep.yAt(t))
        return if (x >= min) x else ceil(min * 1000.0) / 1000.0
    }

    /** 畫線有一段和水平線的夾角小於 [Geometry.LINE_MIN_ANGLE_DEG]（只有畫線會是 true） */
    fun isTooFlat(note: Note): Boolean = note is LineNote && note.firstFlatSegment(sweep) >= 0

    /** 加上 [note] 之後，受影響的每個按下時刻都不超過 [limit] 就回傳 null；超過時回傳那一刻的其他點 */
    fun simultaneousBlockers(note: Note, others: Collection<Note>, limit: Int): List<Note>? {
        val moments = sortedSetOf(note.t)
        for (other in others) if (together(note, other.t)) moments += other.t
        for (moment in moments) {
            val counted = others.filter { together(it, moment) }
            if (counted.size + 1 > limit) return counted
        }
        return null
    }

    /** [note] 在 [moment] 這個按下的時刻算不算「同時」：30 ms 內按下，或正按著（長按、畫線） */
    private fun together(note: Note, moment: Long): Boolean =
        abs(note.t - moment) <= ChartStats.SIMULTANEOUS_WINDOW_MS || (note.t < moment && moment <= note.endMs)

    internal fun shapeOf(note: Note): Shape {
        val headY = sweep.yAt(note.t)
        val headX = note.x * Geometry.ASPECT
        val head = Circle(headX, headY, Geometry.NOTE_RADIUS)
        val from = note.t - leadMs
        val to = note.endMs.toDouble()
        return when (note) {
            is TapNote -> Shape(note, from, to, listOf(head), emptyList())
            is HoldNote -> {
                // 長條從頭沿著判定線前進的方向延伸；跨過轉折點的部分在畫面外，只算看得到的
                val sign = if (sweep.directionAt(note.t.toDouble()) == SweepDirection.DOWN) 1.0 else -1.0
                val tail = (headY + sign * note.durationMs * speedPerMs).coerceIn(0.0, 1.0)
                Shape(note, from, to, listOf(head), listOf(Capsule(headX, headY, headX, tail, Geometry.HOLD_WIDTH / 2)))
            }
            is LineNote -> {
                val targets = ArrayList<Circle>(note.points.size + 1)
                val body = ArrayList<Capsule>(note.points.size)
                targets += head
                var px = headX
                var py = headY
                for (point in note.points) {
                    val x = point.x * Geometry.ASPECT
                    val y = sweep.yAt(point.t)
                    targets += Circle(x, y, Geometry.LINE_DOT_RADIUS)
                    body += Capsule(px, py, x, y, Geometry.LINE_WIDTH / 2)
                    px = x
                    py = y
                }
                Shape(note, from, to, targets, body)
            }
        }
    }

    /** 從 [a] 的角度看，和 [b] 有沒有衝突 */
    internal fun conflict(a: Shape, b: Shape): PlacementProblem? {
        if (!(a.from < b.to && b.from < a.to)) return null
        if (b.body.any { segment -> a.targets.any { covers(segment, it) } }) return PlacementProblem.COVERED_BY_LONG
        if (a.body.any { segment -> b.targets.any { covers(segment, it) } }) return PlacementProblem.COVERS_OTHERS
        for (ca in a.targets) for (cb in b.targets) {
            val dx = ca.x - cb.x
            val dy = ca.y - cb.y
            val limit = (ca.r + cb.r) * (1 - Geometry.TAP_OVERLAP_EPSILON)
            if (dx * dx + dy * dy < limit * limit) return PlacementProblem.TOO_CLOSE
        }
        return null
    }

    private fun covers(segment: Capsule, target: Circle): Boolean {
        val reach = segment.halfWidth + target.r + COVER_MARGIN
        return segment.distanceSquared(target.x, target.y) < reach * reach
    }

    companion object {
        /** 長條、畫線和要按的地方之間多留的邊距（高度單位，原型） */
        const val COVER_MARGIN = 0.01

        /** 修改畫面：超出左右邊界的直接收進邊界內（design S8） */
        fun clampX(x: Double): Double = x.coerceIn(Geometry.X_MIN, Geometry.X_MAX)

        private fun inRange(x: Double): Boolean = x >= Geometry.X_MIN - 1e-9 && x <= Geometry.X_MAX + 1e-9
    }
}

/** 一個點在畫面上的形狀：[from]～[to] 是出現到判定完的時間，座標是高度單位 */
internal class Shape(
    val note: Note,
    val from: Double,
    val to: Double,
    val targets: List<Circle>,
    val body: List<Capsule>,
)

internal class Circle(val x: Double, val y: Double, val r: Double)

/** 有寬度的線段（長條、畫線的連線） */
internal class Capsule(val x1: Double, val y1: Double, val x2: Double, val y2: Double, val halfWidth: Double) {
    fun distanceSquared(px: Double, py: Double): Double {
        val dx = x2 - x1
        val dy = y2 - y1
        val lengthSquared = dx * dx + dy * dy
        val u = if (lengthSquared == 0.0) 0.0 else (((px - x1) * dx + (py - y1) * dy) / lengthSquared).coerceIn(0.0, 1.0)
        val cx = x1 + u * dx - px
        val cy = y1 + u * dy - py
        return cx * cx + cy * cy
    }
}
