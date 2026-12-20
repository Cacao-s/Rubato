package com.ruru.rubato.core.judge

import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.chart.unitCount
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.yAt
import java.util.Collections

/**
 * 一局的判定（F3）。沒有 I/O、沒有時鐘，同樣的輸入一定得到同樣的結果；遊玩畫面邊收觸控邊餵，[Judge.judge] 一次餵完。
 *
 * 規則（F3、design〈節奏點從出現到消失〉）：
 * - 按下要落在節奏點的按範圍內、時間差在 Good 以內；一根手指只按一個點，同時有好幾個可按時取時間最早的、再取最近的。
 * - 過了 Good 還沒按到是 Miss；畫線的線頭沒按到，整條線的點都是 Miss。
 * - 長按：按下時記頭的判定，按到結束才定（結果＝頭的判定）；結束前放開是 Miss。
 * - 畫線：線頭照點擊判；之後判定線經過每個點時，手指還按著、而且在點的附近是 Perfect，不在附近是 Miss；
 *   手指中途離開，這條線剩下的點都是 Miss。
 * - 畫線在轉折點分成兩條：前一條跟完沒放開的手指，下一條的線頭時間到時已經在線頭上，算按下（Perfect）；
 *   線頭時間之後才滑進來，照滑進來的時間差判。
 * - [TouchAction.CANCEL]：結束手指追蹤，不判 Miss；那根手指正在按的長按、畫線回到還沒判定，先前的判定作廢。
 *
 * 事件要照發生順序餵；暫停倒回時時間可以往回走（倒回後已判定完的點不再判定）。
 * CANCEL 之後要先倒回（[advanceTo] 比較早的時間）再繼續，不然作廢的點會照時間判成 Miss；
 * 倒回的起點要在那些點的時間之前（design S6「倒回 T_pre，最少 2 秒」對很長的長按不一定夠）。
 *
 * @param notes 要玩的節奏點（通常是 [com.ruru.rubato.core.chart.Chart.playableNotes]）；判定結果用這個清單的索引
 */
class JudgeSession(
    private val notes: List<Note>,
    private val sweep: Sweep,
    private val config: JudgeConfig = JudgeConfig(),
) {
    /** 判定單位總數 N（F4） */
    val unitCount: Int = notes.unitCount()

    private val order: IntArray = notes.indices
        .sortedWith(compareBy<Int> { notes[it].t }.thenBy { notes[it].x })
        .toIntArray()
    private val sortedTimes = LongArray(order.size) { notes[order[it]].t }
    private val positionOf = IntArray(notes.size).also { positions -> order.forEachIndexed { p, n -> positions[n] = p } }
    private val headY = DoubleArray(notes.size) { sweep.yAt(notes[it].t) }
    private val pointY: Array<DoubleArray?> = Array(notes.size) { n ->
        (notes[n] as? LineNote)?.points?.let { points -> DoubleArray(points.size) { sweep.yAt(points[it].t) } }
    }

    private val states = Array(notes.size) { NoteState.PENDING }
    private val nextPoint = IntArray(notes.size)
    private val headGrade = arrayOfNulls<Grade>(notes.size)
    private val headOffset = DoubleArray(notes.size)
    private val activatedAt = DoubleArray(notes.size)
    private val boundPointer = IntArray(notes.size) { NO_POINTER }
    private val active = ArrayList<Int>()

    private val pointers = LinkedHashMap<Int, Pointer>()
    private val log = ArrayList<Judgment>()
    private var missCursor = 0
    private var chainScanTime = Double.NEGATIVE_INFINITY
    private var now = Double.NEGATIVE_INFINITY

    private class Pointer(var x: Double, var y: Double) {
        var note = NONE
        var chainedUntil = Double.NEGATIVE_INFINITY
    }

    /** 目前有效的判定，照定下來的順序（連擊照這個順序算）；作廢的已經拿掉 */
    val judgments: List<Judgment> = Collections.unmodifiableList(log)

    fun state(noteIndex: Int): NoteState = states[noteIndex]

    /** 長按按著時頭的判定（畫面顯示用）；沒在按是 null */
    fun activeHoldGrade(noteIndex: Int): Grade? = if (states[noteIndex] == NoteState.ACTIVE) headGrade[noteIndex] else null

    val isFinished: Boolean get() = states.all { it == NoteState.DONE }

    fun onTouch(event: TouchEvent): List<JudgeEvent> {
        val out = ArrayList<JudgeEvent>()
        val time = event.timeMs
        advance(time, out)
        when (event.action) {
            TouchAction.DOWN -> {
                if (pointers.containsKey(event.pointerId)) release(event.pointerId, time, out)
                val pointer = Pointer(event.x, event.y)
                pointers[event.pointerId] = pointer
                press(event.pointerId, pointer, time, out)
            }
            TouchAction.MOVE -> pointers[event.pointerId]?.let { pointer ->
                pointer.x = event.x
                pointer.y = event.y
                if (pointer.note == NONE && pointer.chainedUntil >= time) chainOnMove(event.pointerId, pointer, time, out)
            }
            TouchAction.UP -> release(event.pointerId, time, out)
            TouchAction.CANCEL -> {
                cancel(event.pointerId, out)
                return out
            }
        }
        advance(time, out)
        return out
    }

    /** 時間往前走到 [timeMs]：到時間的長按結束、畫線的點、過了 Good 的 Miss 在這裡定 */
    fun advanceTo(timeMs: Double): List<JudgeEvent> = ArrayList<JudgeEvent>().also { advance(timeMs, it) }

    /** 所有手指都取消（暫停），見 [TouchAction.CANCEL] */
    fun cancelAll(): List<JudgeEvent> = ArrayList<JudgeEvent>().also { out ->
        for (id in pointers.keys.toList()) cancel(id, out)
    }

    /** 歌結束：還按著的長按、畫線照時間定完，剩下沒按到的都是 Miss */
    fun finish(): List<JudgeEvent> = advanceTo(Double.POSITIVE_INFINITY)

    private fun advance(limit: Double, out: MutableList<JudgeEvent>) {
        if (limit < now) {
            now = limit
            chainScanTime = minOf(chainScanTime, limit)
            return
        }
        while (true) {
            var bestTime = Double.POSITIVE_INFINITY
            var bestKind = Int.MAX_VALUE
            var bestNote = NONE
            fun offer(time: Double, kind: Int, note: Int) {
                if (time < bestTime ||
                    (time == bestTime && kind < bestKind) ||
                    (time == bestTime && kind == bestKind && positionOf[note] < positionOf[bestNote])
                ) {
                    bestTime = time
                    bestKind = kind
                    bestNote = note
                }
            }

            for (n in active) {
                val due = when (val note = notes[n]) {
                    is HoldNote -> note.endMs.toDouble()
                    is LineNote -> note.points[nextPoint[n]].t.toDouble()
                    is TapNote -> continue
                }
                if (due <= limit) offer(due, KIND_ACTIVE, n)
            }

            val chainLimit = minOf(limit, latestChain())
            if (chainLimit > chainScanTime) {
                val candidate = nextPendingLineAfter(chainScanTime)
                if (candidate != NONE && notes[candidate].t <= chainLimit) offer(notes[candidate].t.toDouble(), KIND_CHAIN, candidate)
            }

            while (missCursor < order.size && states[order[missCursor]] != NoteState.PENDING) missCursor++
            if (missCursor < order.size) {
                val n = order[missCursor]
                val due = notes[n].t + config.goodMs
                if (due < limit) offer(due, KIND_MISS, n)
            }

            if (bestNote == NONE) break
            when (bestKind) {
                KIND_ACTIVE -> progressActive(bestNote, bestTime, out)
                KIND_CHAIN -> {
                    chainAt(bestTime, out)
                    chainScanTime = bestTime
                }
                else -> miss(bestNote, bestTime, out)
            }
        }
        now = limit
        chainScanTime = maxOf(chainScanTime, limit)
    }

    private fun progressActive(n: Int, due: Double, out: MutableList<JudgeEvent>) {
        val time = maxOf(due, activatedAt[n])
        when (val note = notes[n]) {
            is HoldNote -> {
                emit(Judgment(n, 0, headGrade[n]!!, time, headOffset[n]), out)
                finishActive(n)
            }
            is LineNote -> {
                val index = nextPoint[n]
                val pointer = pointers.getValue(boundPointer[n])
                val point = note.points[index]
                val distance = Geometry.distance(pointer.x, pointer.y, point.x, pointY[n]!![index])
                val grade = if (distance <= config.lineFollowRadius) Grade.PERFECT else Grade.MISS
                emit(Judgment(n, index + 1, grade, time, null), out)
                nextPoint[n] = index + 1
                if (nextPoint[n] == note.points.size) {
                    finishActive(n)
                    pointer.chainedUntil = time + config.lineChainWindowMs
                    chainImmediately(pointer, time, out)
                }
            }
            is TapNote -> error("tap is never active")
        }
    }

    private fun miss(n: Int, time: Double, out: MutableList<JudgeEvent>) {
        for (unit in 0 until notes[n].unitCount) emit(Judgment(n, unit, Grade.MISS, time, null), out)
        states[n] = NoteState.DONE
    }

    private fun press(pointerId: Int, pointer: Pointer, time: Double, out: MutableList<JudgeEvent>) {
        val n = findHittable(pointer, time, lineOnly = false)
        if (n == NONE) return
        val offset = time - notes[n].t
        start(n, pointerId, pointer, config.gradeFor(offset)!!, offset, time, out)
    }

    /** 前一條畫線剛跟完：線頭時間已經到了（Good 以內）、手指就在線頭上的下一條，照時間差算按下 */
    private fun chainImmediately(pointer: Pointer, time: Double, out: MutableList<JudgeEvent>) {
        val n = findHittable(pointer, time, lineOnly = true)
        if (n == NONE) return
        val offset = time - notes[n].t
        start(n, pointerIdOf(pointer), pointer, config.gradeFor(offset)!!, offset, time, out)
    }

    /** 線頭時間到：同一個時間的每一條畫線，各找一根等在線頭上、前一條剛跟完的手指 */
    private fun chainAt(time: Double, out: MutableList<JudgeEvent>) {
        var position = firstPositionAtOrAfter(time)
        while (position < order.size && sortedTimes[position] <= time) {
            val n = order[position]
            position++
            if (states[n] == NoteState.PENDING && notes[n] is LineNote) chainAtHead(n, out)
        }
    }

    /** 等在線頭上的手指算準時按下（Perfect） */
    private fun chainAtHead(n: Int, out: MutableList<JudgeEvent>) {
        val note = notes[n]
        val time = note.t.toDouble()
        var chosen: Map.Entry<Int, Pointer>? = null
        var chosenDistance = Double.POSITIVE_INFINITY
        for (entry in pointers.entries) {
            val pointer = entry.value
            if (pointer.note != NONE || pointer.chainedUntil < time) continue
            val distance = Geometry.distance(pointer.x, pointer.y, note.x, headY[n])
            if (distance <= config.hitRadius && distance < chosenDistance) {
                chosen = entry
                chosenDistance = distance
            }
        }
        chosen?.let { start(n, it.key, it.value, Grade.PERFECT, 0.0, time, out) }
    }

    /** 前一條剛跟完的手指，在線頭時間之後才滑進線頭 */
    private fun chainOnMove(pointerId: Int, pointer: Pointer, time: Double, out: MutableList<JudgeEvent>) {
        val n = findHittable(pointer, time, lineOnly = true)
        if (n == NONE) return
        val offset = time - notes[n].t
        start(n, pointerId, pointer, config.gradeFor(offset)!!, offset, time, out)
    }

    private fun start(n: Int, pointerId: Int, pointer: Pointer, grade: Grade, offset: Double, time: Double, out: MutableList<JudgeEvent>) {
        when (val note = notes[n]) {
            is TapNote -> {
                emit(Judgment(n, 0, grade, time, offset), out)
                states[n] = NoteState.DONE
            }
            is HoldNote -> {
                activate(n, pointerId, pointer, grade, offset, time)
                out += JudgeEvent.HoldPressed(n, grade, offset, time)
            }
            is LineNote -> {
                emit(Judgment(n, 0, grade, time, offset), out)
                activate(n, pointerId, pointer, grade, offset, time)
                if (note.points.isEmpty()) finishActive(n)
            }
        }
    }

    private fun activate(n: Int, pointerId: Int, pointer: Pointer, grade: Grade, offset: Double, time: Double) {
        states[n] = NoteState.ACTIVE
        headGrade[n] = grade
        headOffset[n] = offset
        activatedAt[n] = time
        nextPoint[n] = 0
        boundPointer[n] = pointerId
        pointer.note = n
        pointer.chainedUntil = Double.NEGATIVE_INFINITY
        active += n
    }

    private fun finishActive(n: Int) {
        states[n] = NoteState.DONE
        pointers[boundPointer[n]]?.note = NONE
        boundPointer[n] = NO_POINTER
        active.remove(n)
    }

    private fun release(pointerId: Int, time: Double, out: MutableList<JudgeEvent>) {
        val pointer = pointers.remove(pointerId) ?: return
        val n = pointer.note
        if (n == NONE) return
        when (val note = notes[n]) {
            is HoldNote -> {
                val held = time >= note.endMs - config.holdReleaseToleranceMs
                emit(Judgment(n, 0, if (held) headGrade[n]!! else Grade.MISS, time, if (held) headOffset[n] else null), out)
            }
            is LineNote -> for (index in nextPoint[n] until note.points.size) {
                emit(Judgment(n, index + 1, Grade.MISS, time, null), out)
            }
            is TapNote -> Unit
        }
        finishActive(n)
    }

    private fun cancel(pointerId: Int, out: MutableList<JudgeEvent>) {
        val pointer = pointers.remove(pointerId) ?: return
        val n = pointer.note
        if (n == NONE) return
        val voided = log.filter { it.noteIndex == n }
        log.removeAll { it.noteIndex == n }
        states[n] = NoteState.PENDING
        headGrade[n] = null
        nextPoint[n] = 0
        boundPointer[n] = NO_POINTER
        active.remove(n)
        missCursor = minOf(missCursor, positionOf[n])
        out += JudgeEvent.Voided(n, voided)
    }

    /**
     * 在 [time] 按得到的點：時間差在 Good 以內、還沒判定、按範圍蓋到手指；取時間最早的，再取最近的。
     * [lineOnly] 是接續畫線用的：只找線頭時間已經到了的畫線。
     */
    private fun findHittable(pointer: Pointer, time: Double, lineOnly: Boolean): Int {
        val to = if (lineOnly) time else time + config.goodMs
        var best = NONE
        var bestDistance = Double.POSITIVE_INFINITY
        var position = firstPositionAtOrAfter(time - config.goodMs)
        while (position < order.size && sortedTimes[position] <= to) {
            val n = order[position]
            position++
            if (states[n] != NoteState.PENDING) continue
            if (lineOnly && notes[n] !is LineNote) continue
            if (config.gradeFor(time - notes[n].t) == null) continue
            if (best != NONE && notes[n].t > notes[best].t) break
            val distance = Geometry.distance(pointer.x, pointer.y, notes[n].x, headY[n])
            if (distance <= config.hitRadius && distance < bestDistance) {
                best = n
                bestDistance = distance
            }
        }
        return best
    }

    private fun nextPendingLineAfter(time: Double): Int {
        var position = firstPositionAfter(time)
        while (position < order.size) {
            val n = order[position]
            if (states[n] == NoteState.PENDING && notes[n] is LineNote) return n
            position++
        }
        return NONE
    }

    private fun latestChain(): Double {
        var latest = Double.NEGATIVE_INFINITY
        for (pointer in pointers.values) if (pointer.note == NONE && pointer.chainedUntil > latest) latest = pointer.chainedUntil
        return latest
    }

    private fun pointerIdOf(pointer: Pointer): Int = pointers.entries.first { it.value === pointer }.key

    private fun firstPositionAtOrAfter(time: Double): Int {
        var low = 0
        var high = sortedTimes.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (sortedTimes[mid] < time) low = mid + 1 else high = mid
        }
        return low
    }

    private fun firstPositionAfter(time: Double): Int {
        var low = 0
        var high = sortedTimes.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (sortedTimes[mid] <= time) low = mid + 1 else high = mid
        }
        return low
    }

    private fun emit(judgment: Judgment, out: MutableList<JudgeEvent>) {
        log += judgment
        out += JudgeEvent.Judged(judgment)
    }

    private companion object {
        const val NONE = -1
        const val NO_POINTER = Int.MIN_VALUE
        const val KIND_ACTIVE = 0
        const val KIND_CHAIN = 1
        const val KIND_MISS = 2
    }
}
