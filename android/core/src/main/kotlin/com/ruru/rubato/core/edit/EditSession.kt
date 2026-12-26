package com.ruru.rubato.core.edit

import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.NoteCounts
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.difficulty.Difficulty

/**
 * 修改關卡（S8）某一刻的內容：譜面加上範圍（S31 改範圍也是一步）。
 * 範圍外的點收起來（M-13），[playable] 只看範圍內、啟用中的點。
 */
class EditState(
    val chart: Chart,
    val rangeStartMs: Long,
    val rangeEndMs: Long,
) {
    val playable: List<Note> by lazy { chart.playableNotes(rangeStartMs, rangeEndMs) }

    /** 難度（F5）：每次加、刪、拉桿、改範圍後重算 */
    val difficulty: Int by lazy { Difficulty.of(playable, rangeStartMs, rangeEndMs) }

    val autoCount: Int by lazy { playable.count { it.source == NoteSource.AUTO } }
    val manualCount: Int by lazy { playable.count { it.source == NoteSource.MANUAL } }
    val counts: NoteCounts by lazy { ChartStats.counts(playable) }

    fun copy(chart: Chart = this.chart, rangeStartMs: Long = this.rangeStartMs, rangeEndMs: Long = this.rangeEndMs) =
        EditState(chart, rangeStartMs, rangeEndMs)

    /**
     * The same level for a copy of the song in which every moment comes [offsetMs] later.
     * Null when too little of it would be left.
     */
    fun shifted(offsetMs: Long): EditState? {
        val start = maxOf(rangeStartMs + offsetMs, 0)
        val end = rangeEndMs + offsetMs
        if (RangeRules.validate(start, end) != null) return null
        return EditState(chart.shifted(offsetMs), start, end).takeIf { it.playable.isNotEmpty() }
    }
}

/**
 * 一次修改的紀錄（design S8〈其他功能〉）：復原、重做、有沒有沒存的修改。
 * - 每加、刪一個點算一步；拉桿放開算一步；改範圍套用算一步（呼叫 [commit] 一次就是一步）。
 * - 最多 [maxSteps] 步，超過就丟最舊的；離開 S8 就清掉（這個物件不存檔）。
 * - 有沒有沒存的修改看「現在這一步」是不是存檔時那一步：改完又復原回去，算沒改；存檔後再復原，算有改。
 */
class EditSession(
    initial: EditState,
    /** 從草稿接著改（S33）：一開始就算有沒存的修改 */
    startDirty: Boolean = false,
    /** 括號比的基準：接著改時要用存檔的關卡難度，不是草稿的 */
    baseDifficulty: Int = initial.difficulty,
    val maxSteps: Int = MAX_STEPS,
) {
    private class Step(val state: EditState, val id: Long)

    private val undoStack = ArrayDeque<Step>()
    private val redoStack = ArrayDeque<Step>()
    private var nextId = 0L
    private var current = Step(initial, nextId++)
    private var savedId = if (startDirty) NEVER_SAVED else current.id

    /** 這次打開時的難度，上方工具列的「（+3）」拿它比 */
    val openedDifficulty: Int = baseDifficulty

    val state: EditState get() = current.state
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val isDirty: Boolean get() = current.id != savedId

    /** 至少 1 個節奏點才能存檔（F6：分數每個點平分 1,000,000，0 個點算不出來） */
    val canSave: Boolean get() = state.playable.isNotEmpty()

    /** 難度的變化（上方工具列的括號） */
    val difficultyDelta: Int get() = state.difficulty - openedDifficulty

    /** 記一步：[next] 變成現在的內容，重做的紀錄清掉 */
    fun commit(next: EditState) {
        undoStack.addLast(current)
        while (undoStack.size > maxSteps) undoStack.removeFirst()
        redoStack.clear()
        current = Step(next, nextId++)
    }

    fun undo(): Boolean {
        val previous = undoStack.removeLastOrNull() ?: return false
        redoStack.addLast(current)
        current = previous
        return true
    }

    fun redo(): Boolean {
        val next = redoStack.removeLastOrNull() ?: return false
        undoStack.addLast(current)
        current = next
        return true
    }

    /** Moves every step of the history along with the song. A step that cannot move stays where it is. */
    fun shift(offsetMs: Long) {
        fun moved(step: Step) = Step(step.state.shifted(offsetMs) ?: step.state, step.id)
        undoStack.replaceAll(::moved)
        redoStack.replaceAll(::moved)
        current = moved(current)
    }

    /** 存檔完成（或草稿已經另外處理）：現在這一步算「已存」 */
    fun markSaved() {
        savedId = current.id
    }

    companion object {
        const val MAX_STEPS = 100
        private const val NEVER_SAVED = -1L
    }
}
