package com.ruru.rubato.core.generator

import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.NoteKind
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.geometry.Geometry
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * 一個還沒決定 x 的點。畫線的 [lineShapes] 是每個點相對線頭的 x 位移（不含線頭），每一種各試一次。
 * [targetX] 是「跟著音高走」的目標 x（線頭＋每個點），沒有音高時是 null。
 */
internal class NoteSpec(
    val t: Long,
    val kind: NoteKind,
    val importance: Double,
    val durationMs: Long = 0,
    val pointTimes: List<Long> = emptyList(),
    val lineShapes: List<DoubleArray> = emptyList(),
    val targetX: DoubleArray? = null,
    val pitch: Int? = null,
    val lastPitch: Int? = pitch,
) {
    val variants: Int get() = if (kind == NoteKind.LINE) lineShapes.size else 1

    fun build(x: Double, variant: Int = 0, enabled: Boolean = true): Note = when (kind) {
        NoteKind.TAP -> TapNote(t, x, NoteSource.AUTO, importance, enabled)
        NoteKind.HOLD -> HoldNote(t, x, durationMs, NoteSource.AUTO, importance, enabled)
        NoteKind.LINE -> {
            val offsets = lineShapes[variant]
            LineNote(t, x, pointTimes.mapIndexed { i, pt -> LinePoint(pt, round3(x + offsets[i])) }, NoteSource.AUTO, importance, enabled)
        }
    }

    companion object {
        /** 已經在譜面上的點：時間、種類、畫線的形狀照舊，只換 x（整首加減重新擺位置用） */
        fun of(note: Note): NoteSpec = when (note) {
            is TapNote -> NoteSpec(note.t, NoteKind.TAP, note.importance ?: 0.0)
            is HoldNote -> NoteSpec(note.t, NoteKind.HOLD, note.importance ?: 0.0, durationMs = note.durationMs)
            is LineNote -> NoteSpec(
                note.t,
                NoteKind.LINE,
                note.importance ?: 0.0,
                pointTimes = note.points.map { it.t },
                lineShapes = listOf(DoubleArray(note.points.size) { note.points[it].x - note.x }),
            )
        }
    }
}

/**
 * 貪婪擺放（D-46）：已經放好的點照時間排著，新的點試每個候選 x，濾掉衝突，取分數最高的；同分取 x 小的。
 * 同時數的上限 [limit]：自動產生 2（D-61）。
 */
internal class Placer(
    private val rules: NotePlacement,
    private val config: PlacementConfig,
    private val limit: Int = ChartStats.MAX_SIMULTANEOUS_AUTO,
) {
    private class Placed(val shape: Shape, val lastPitch: Int?) {
        val note: Note get() = shape.note
        val lastX: Double get() = (note as? LineNote)?.points?.lastOrNull()?.x ?: note.x
    }

    private val placed = ArrayList<Placed>()
    private var longestMs = 0.0
    private val leadMs = rules.tPre.passes * rules.sweep.passMs
    private val xs: List<Double> = candidateXs(config.xStep)

    val notes: List<Note> get() = placed.map { it.note }

    fun add(note: Note, lastPitch: Int? = null) {
        val shape = rules.shapeOf(note)
        var index = placed.size
        while (index > 0 && placed[index - 1].note.t > note.t) index--
        placed.add(index, Placed(shape, lastPitch))
        longestMs = max(longestMs, (note.endMs - note.t).toDouble())
    }

    fun remove(note: Note) {
        val index = placed.indexOfFirst { it.note === note }
        if (index >= 0) placed.removeAt(index)
    }

    /** 放得下就回傳 null，放不下回傳原因 */
    fun check(note: Note): PlacementProblem? {
        if (!rules.inBounds(note)) return PlacementProblem.OUT_OF_BOUNDS
        if (rules.isTooFlat(note)) return PlacementProblem.LINE_TOO_FLAT
        val shape = rules.shapeOf(note)
        val near = nearby(shape.from, shape.to)
        if (rules.simultaneousBlockers(note, near.map { it.note }, limit) != null) return PlacementProblem.TOO_MANY_SIMULTANEOUS
        for (other in near) rules.conflict(shape, other.shape)?.let { return it }
        return null
    }

    /** 同時數超過上限的話，換到哪個 x 都放不下 */
    fun crowded(spec: NoteSpec): Boolean {
        val probe = spec.build(0.5)
        val shape = rules.shapeOf(probe)
        return rules.simultaneousBlockers(probe, nearby(shape.from, shape.to).map { it.note }, limit) != null
    }

    /**
     * 分數最高的位置。[requireFit] 是 false 時不管衝突（只守邊界），給未啟用的候選一個暫定位置（M-16）。
     * 放不下回傳 null。
     */
    fun best(spec: NoteSpec, requireFit: Boolean = true): Note? {
        if (requireFit && crowded(spec)) return null
        val prev = previousOf(spec.t)
        val partners = partnersOf(spec.t)
        var best: Note? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (x in xs) {
            for (variant in 0 until spec.variants) {
                val note = spec.build(x, variant)
                if (!rules.inBounds(note)) continue
                if (requireFit && check(note) != null) continue
                val score = score(note, spec, prev, partners) - config.overlapWeight * softOverlap(note)
                if (score > bestScore + SCORE_EPS) {
                    best = note
                    bestScore = score
                }
            }
        }
        return best
    }

    /** Adds a finished note where it is, or as little to the side as its neighbours allow. */
    fun settle(note: Note): Note {
        val still = rules.shapeOf(note)
        val near = nearby(still.from, still.to).map { it.shape }
        var best: Note? = null
        var fewest = Int.MAX_VALUE
        for (x in listOf(note.x) + xs.sortedBy { abs(it - note.x) }) {
            val moved = note.movedTo(x)
            if (!rules.inBounds(moved)) continue
            val shape = rules.shapeOf(moved)
            val clashes = near.count { rules.conflict(shape, it) != null }
            if (clashes < fewest) {
                best = moved
                fewest = clashes
            }
            if (clashes == 0) break
        }
        return (best ?: rules.clearOfPause(note)).also(::add)
    }

    /** 同時的兩個點擊：左右對稱一起找（[a] 在左半邊），找不到回傳 null */
    fun bestPair(a: NoteSpec, b: NoteSpec): Pair<Note, Note>? {
        if (crowded(a)) return null
        val prev = previousOf(a.t)
        var best: Pair<Note, Note>? = null
        var bestScore = Double.NEGATIVE_INFINITY
        for (x in xs) {
            if (x >= 0.5) break
            val left = a.build(x)
            if (check(left) != null) continue
            add(left)
            val right = b.build(round3(1.0 - x))
            val fits = check(right) == null
            val score = if (fits) {
                score(left, a, prev, emptyList()) + score(right, b, prev, partnersOf(b.t)) - config.overlapWeight * (softOverlap(left) + softOverlap(right))
            } else {
                0.0
            }
            remove(left)
            if (fits && score > bestScore + SCORE_EPS) {
                best = left to right
                bestScore = score
            }
        }
        return best
    }

    private fun score(note: Note, spec: NoteSpec, prev: Placed?, partners: List<Placed>): Double {
        val x = note.x
        var score = -config.centerWeight * abs(x - 0.5)
        score -= config.clusterWeight * crowding(x, note.t)
        if (prev != null && prev.note.endMs <= note.t) {
            val prevX = prev.lastX
            val gapMs = note.t - prev.note.endMs
            score -= config.moveWeight * abs(x - prevX)
            val speed = abs(x - prevX) / max(gapMs / 1000.0, MIN_GAP_SEC)
            if (speed > config.comfortSpeed) score -= config.comfortWeight * (speed - config.comfortSpeed)
            if (gapMs < config.alternateMs && (x - 0.5) * (prevX - 0.5) < 0) score += config.alternateWeight
            val samePitch = spec.pitch != null && spec.pitch == prev.lastPitch
            if (abs(x - prevX) < config.repeatTolerance && !samePitch) score -= config.repeatWeight
        }
        val targets = spec.targetX
        if (targets != null) {
            val xsOfNote = if (note is LineNote) listOf(note.x) + note.points.map { it.x } else listOf(note.x)
            var miss = 0.0
            for (i in xsOfNote.indices) miss += abs(xsOfNote[i] - targets[min(i, targets.size - 1)])
            score -= config.pitchWeight * miss / xsOfNote.size
        }
        for (partner in partners) {
            val px = partner.note.x
            score -= config.symmetryWeight * abs(x - (1.0 - px))
            score += config.spreadWeight * min(abs(x - px), config.spreadCap)
        }
        return score
    }

    /**
     * 擠不擠：[x] 離最近放好的 [PlacementConfig.clusterHistory] 個點有多近，每個點是一個高斯（寬度 [PlacementConfig.clusterSigma]）。
     * 沒有這一項，沒有音高可以跟的時候，所有點都會往同一小塊區域聚（2026-12-22 實機：全擠在寬度的 40%～60%）。
     */
    private fun crowding(x: Double, t: Long): Double {
        var sum = 0.0
        var i = lowerBound(t - ChartStats.SIMULTANEOUS_WINDOW_MS) - 1
        var count = 0
        val sigma = config.clusterSigma
        while (i >= 0 && count < config.clusterHistory) {
            val d = (x - placed[i].lastX) / sigma
            sum += exp(-d * d)
            i--
            count++
        }
        return sum
    }

    /** 這個點的圓和旁邊同時在畫面上的點的圓疊了多少：每一對 (2r − 圓心距離) ÷ 2r，沒疊到是 0 */
    private fun softOverlap(note: Note): Double {
        val shape = rules.shapeOf(note)
        var total = 0.0
        for (other in nearby(shape.from, shape.to)) {
            for (ca in shape.targets) for (cb in other.shape.targets) {
                val reach = ca.r + cb.r
                val distance = hypot(ca.x - cb.x, ca.y - cb.y)
                if (distance < reach) total += (reach - distance) / reach
            }
        }
        return total
    }

    /** 時間在 [t] 之前（不算同時的）最後一個放好的點 */
    private fun previousOf(t: Long): Placed? = placed.getOrNull(lowerBound(t - ChartStats.SIMULTANEOUS_WINDOW_MS) - 1)

    /** 第一個時間 ≥ [t] 的位置 */
    private fun lowerBound(t: Long): Int {
        var low = 0
        var high = placed.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (placed[mid].note.t < t) low = mid + 1 else high = mid
        }
        return low
    }

    private fun partnersOf(t: Long): List<Placed> =
        nearbyByTime(t - ChartStats.SIMULTANEOUS_WINDOW_MS, t + ChartStats.SIMULTANEOUS_WINDOW_MS)
            .filter { abs(it.note.t - t) <= ChartStats.SIMULTANEOUS_WINDOW_MS }

    /** 在畫面上的時間和 [from]～[to] 重疊的放好的點 */
    private fun nearby(from: Double, to: Double): List<Placed> =
        nearbyByTime((from - longestMs).toLong() - 1, (to + leadMs).toLong() + 1)
            .filter { it.shape.from < to && from < it.shape.to }

    private fun nearbyByTime(fromT: Long, toT: Long): List<Placed> {
        val result = ArrayList<Placed>()
        var i = lowerBound(fromT)
        while (i < placed.size && placed[i].note.t <= toT) {
            result += placed[i]
            i++
        }
        return result
    }

    companion object {
        private const val SCORE_EPS = 1e-9
        private const val MIN_GAP_SEC = 0.05

        /** 0.5 往兩邊每 [step] 一格，只留邊界內的，由小到大 */
        fun candidateXs(step: Double): List<Double> {
            val steps = ((0.5 - Geometry.X_MIN) / step).toInt()
            return (-steps..steps).map { round3(0.5 + it * step) }.filter { it >= Geometry.X_MIN && it <= Geometry.X_MAX }
        }
    }
}

internal fun round3(value: Double): Double = (value * 1000.0).roundToLong() / 1000.0

internal fun round1(value: Double): Double = (value * 10.0).roundToLong() / 10.0

internal fun Note.movedTo(x: Double): Note = when {
    x == this.x -> this
    this is TapNote -> copy(x = x)
    this is HoldNote -> copy(x = x)
    this is LineNote -> copy(x = x, points = points.map { it.copy(x = round3(it.x + x - this.x)) })
    else -> error("unknown note")
}

internal fun Note.withEnabled(enabled: Boolean): Note = when (this) {
    is TapNote -> copy(enabled = enabled)
    is HoldNote -> copy(enabled = enabled)
    is LineNote -> copy(enabled = enabled)
}

internal fun Note.withImportance(importance: Double): Note = when (this) {
    is TapNote -> copy(importance = importance)
    is HoldNote -> copy(importance = importance)
    is LineNote -> copy(importance = importance)
}

/** 譜面的排序（ChartJson 也照這個排）：時間，再 x */
internal val NOTE_ORDER: Comparator<Note> = compareBy<Note> { it.t }.thenBy { it.x }
