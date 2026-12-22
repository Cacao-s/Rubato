package com.ruru.rubato.core.edit

import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.Density
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.generator.DensityAdjuster
import com.ruru.rubato.core.generator.NOTE_ORDER
import com.ruru.rubato.core.generator.NotePlacement
import com.ruru.rubato.core.generator.PlacementProblem
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.yAt
import kotlin.math.abs

/** 加一個點的結果 */
sealed interface AddResult {
    /** 加上了；[exceedsFingers] 是超過這台手機測到的手指數（照樣加上，提示一次，D-67） */
    class Added(val state: EditState, val note: Note, val exceedsFingers: Boolean = false) : AddResult

    /** 沒加：[note] 是想加的點（畫面標紅色虛框）、[blockers] 是擋到的點（標紅 1.5 秒） */
    class Rejected(val reason: AddRejection, val note: Note, val blockers: List<Note> = emptyList()) : AddResult
}

/** 手動加點被擋的原因；提示文字在 app 的字串資源（`s8_reject_*`，design S8〈手動加點違反規則時〉） */
enum class AddRejection {
    DUPLICATE,
    OUT_OF_RANGE,
    COVERED_BY_LONG,
    COVERS_OTHERS,
    TOO_CLOSE,
    TOO_MANY_SIMULTANEOUS,
    FLAT_LINE,
    ;

    companion object {
        fun of(problem: PlacementProblem): AddRejection = when (problem) {
            PlacementProblem.COVERED_BY_LONG -> COVERED_BY_LONG
            PlacementProblem.COVERS_OTHERS -> COVERS_OTHERS
            PlacementProblem.TOO_CLOSE -> TOO_CLOSE
            PlacementProblem.TOO_MANY_SIMULTANEOUS -> TOO_MANY_SIMULTANEOUS
            // 超出左右邊界、碰到暫停鍵的，在加點之前就收好了，不會走到這裡
            PlacementProblem.OUT_OF_BOUNDS -> TOO_CLOSE
            PlacementProblem.LINE_TOO_FLAT -> FLAT_LINE
        }
    }
}

/** 整首加減的結果：[maxedOut] 是拉高了但點數沒變多（提示「能加的點都加上了」） */
class DensityResult(val state: EditState, val maxedOut: Boolean)

/**
 * 修改關卡對譜面的動作（F6、design S8、S30）。每個動作回傳新的 [EditState]，不改原來的；記不記一步由 [EditSession.commit] 決定。
 * 擺放規則和自動產生共用 [NotePlacement]（D-46）：手動加的點同一時間最多 10 個（D-61）。
 */
object ChartEditing {
    /** 手動加的點最多同時 10 個 */
    const val MAX_SIMULTANEOUS = ChartStats.MAX_SIMULTANEOUS_MANUAL

    /** 同一個地方算「已經有點了」：時間差（毫秒）、距離（高度單位）以內 */
    private const val DUPLICATE_MS = 50L
    private const val DUPLICATE_DISTANCE = Geometry.NOTE_RADIUS * 0.8

    /** 左右超出邊界的收進邊界內（design S8，不提示） */
    fun clampX(x: Double): Double = NotePlacement.clampX(x)

    fun manualTap(t: Long, x: Double): TapNote = TapNote(t, clampX(x), NoteSource.MANUAL, null, true)

    fun manualHold(t: Long, x: Double, durationMs: Long): HoldNote =
        HoldNote(t, clampX(x), durationMs, NoteSource.MANUAL, null, true)

    /** [points] 是線頭之後的點，時間要嚴格遞增、都在線頭之後 */
    fun manualLine(t: Long, x: Double, points: List<LinePoint>): LineNote =
        LineNote(
            t, clampX(x),
            points.map { LinePoint(it.t, clampX(it.x)) },
            NoteSource.MANUAL, null, true,
        )

    /**
     * 加一個手動的點。[maxFingers] 是這台手機測到的手指數（還沒測就是 null）。
     * 碰到暫停鍵的先往右推開（[NotePlacement.clearOfPause]，不擋）；再看範圍、重複，照 [NotePlacement] 檢查，沒過就不加。
     */
    fun add(state: EditState, requested: Note, maxFingers: Int? = null): AddResult {
        val placement = NotePlacement(state.chart.sweep)
        val note = placement.clearOfPause(requested)
        if (note.t < state.rangeStartMs || note.t >= state.rangeEndMs) return AddResult.Rejected(AddRejection.OUT_OF_RANGE, note)
        findDuplicate(state, note)?.let { return AddResult.Rejected(AddRejection.DUPLICATE, note, listOf(it)) }
        val check = placement.check(note, state.playable, MAX_SIMULTANEOUS)
        if (!check.ok) return AddResult.Rejected(AddRejection.of(check.problem!!), note, check.blockers)
        val chart = state.chart.copy(notes = (state.chart.notes + note).sortedWith(NOTE_ORDER))
        val next = state.copy(chart = chart)
        val exceeds = maxFingers != null && run {
            val near = { n: Note -> n.endMs >= note.t - REACH_MS && n.t <= note.endMs + REACH_MS }
            ChartStats.maxSimultaneous(next.playable.filter(near)) > maxFingers &&
                ChartStats.maxSimultaneous(state.playable.filter(near)) <= maxFingers
        }
        return AddResult.Added(next, note, exceeds)
    }

    /** 算手指數時只看和新點時間靠近的點，省得整份重算 */
    private const val REACH_MS = 100L

    private fun findDuplicate(state: EditState, note: Note): Note? {
        val sweep = state.chart.sweep
        val y = sweep.yAt(note.t)
        return state.playable.firstOrNull {
            abs(it.t - note.t) <= DUPLICATE_MS &&
                Geometry.distance(it.x, sweep.yAt(it.t), note.x, y) < DUPLICATE_DISTANCE
        }
    }

    /**
     * 減少模式：刪掉一個點（畫線整條）。刪掉的自動點，`density.base` 跟著減，拉桿之後不會把它補回來（D-45、D-59、M-12）。
     * [note] 要是 [state] 裡的那個物件。
     */
    fun remove(state: EditState, note: Note): EditState {
        val index = state.chart.notes.indexOfFirst { it === note }
        if (index < 0) return state
        val notes = state.chart.notes.toMutableList().also { it.removeAt(index) }
        val base = if (note.source == NoteSource.AUTO && note.enabled) maxOf(0, state.chart.density.base - 1) else state.chart.density.base
        val density = Density(state.chart.density.value, base)
        return state.copy(chart = state.chart.copy(notes = notes, density = density))
    }

    /** 整首加減（S30）：拉桿拉到 [value]（0.5～2.0），手動加的點不動（D-59） */
    fun applyDensity(state: EditState, value: Double): DensityResult {
        val adjusted = state.copy(chart = DensityAdjuster.apply(state.chart, value))
        val raised = adjusted.chart.density.value > state.chart.density.value
        return DensityResult(adjusted, maxedOut = raised && adjusted.autoCount <= state.autoCount)
    }

    /** 改範圍套用：範圍換掉，範圍外的點收起來、範圍內的收起來的點回來（M-13，用時間判斷，不動 [Chart.notes]） */
    fun withRange(state: EditState, startMs: Long, endMs: Long): EditState = state.copy(rangeStartMs = startMs, rangeEndMs = endMs)
}
