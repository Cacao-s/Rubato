package com.ruru.rubato.core.judge

import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.yAt
import com.ruru.rubato.core.judge.Grade.GOOD
import com.ruru.rubato.core.judge.Grade.GREAT
import com.ruru.rubato.core.judge.Grade.MISS
import com.ruru.rubato.core.judge.Grade.PERFECT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JudgeTest {
    /** 一趟 2 秒、起點 0、第一趟往下：0～2000 ms 從 Y_TOP 走到 Y_BOT，之後往上 */
    private val sweep = Sweep(2000, 0, Geometry.Y_TOP, Geometry.Y_BOT, SweepDirection.DOWN)

    private fun tap(t: Long, x: Double) = TapNote(t, x, NoteSource.MANUAL)
    private fun hold(t: Long, x: Double, d: Long) = HoldNote(t, x, d, NoteSource.MANUAL)
    private fun line(t: Long, x: Double, vararg points: Pair<Long, Double>) =
        LineNote(t, x, points.map { LinePoint(it.first, it.second) }, NoteSource.MANUAL)

    private fun y(t: Long) = sweep.yAt(t)
    private fun down(time: Double, x: Double, y: Double, id: Int = 0) = TouchEvent(time, id, TouchAction.DOWN, x, y)
    private fun move(time: Double, x: Double, y: Double, id: Int = 0) = TouchEvent(time, id, TouchAction.MOVE, x, y)
    private fun up(time: Double, x: Double = 0.0, y: Double = 0.0, id: Int = 0) = TouchEvent(time, id, TouchAction.UP, x, y)
    private fun downOn(note: Note, time: Double, id: Int = 0) = down(time, note.x, y(note.t), id)
    private fun moveOn(point: LinePoint, time: Double, id: Int = 0) = move(time, point.x, y(point.t), id)

    private fun judge(notes: List<Note>, vararg events: TouchEvent, config: JudgeConfig = JudgeConfig()) =
        Judge.judge(notes, sweep, events.toList(), config)

    private fun JudgeResult.grades() = judgments.map { it.grade }

    // ---- 點擊 ----

    @Test
    fun tapGradeFollowsTheTimingWindows() {
        val note = tap(1000, 0.5)
        val cases = listOf(
            0.0 to PERFECT, 50.0 to PERFECT, -50.0 to PERFECT,
            50.5 to GREAT, -100.0 to GREAT, 100.0 to GREAT,
            100.5 to GOOD, -150.0 to GOOD, 150.0 to GOOD,
            150.5 to MISS, -150.5 to MISS,
        )
        for ((offset, grade) in cases) {
            val result = judge(listOf(note), downOn(note, 1000 + offset), up(1000 + offset + 50))
            assertEquals("offset $offset", grade, result.gradeOf(0))
            if (grade != MISS) assertEquals(offset, result.judgments.single().offsetMs!!, 1e-9)
        }
    }

    @Test
    fun tapMissesWhenNotPressedOrPressedOutsideTheHitArea() {
        val note = tap(1000, 0.5)
        val noTouch = judge(listOf(note))
        assertEquals(listOf(MISS), noTouch.grades())
        assertEquals(1150.0, noTouch.judgments.single().timeMs, 0.0)
        assertNull(noTouch.judgments.single().offsetMs)

        val radius = Geometry.HIT_RADIUS
        assertEquals(PERFECT, judge(listOf(note), down(1000.0, 0.5, y(1000) + radius * 0.99)).gradeOf(0))
        assertEquals(MISS, judge(listOf(note), down(1000.0, 0.5, y(1000) + radius * 1.01)).gradeOf(0))
        // x 方向要乘 16/9：x 差 0.05 是 0.089 個高度單位，超出 1.3 r
        assertEquals(MISS, judge(listOf(note), down(1000.0, 0.55, y(1000))).gradeOf(0))
    }

    @Test
    fun missIsDecidedOnlyAfterTheGoodWindowPasses() {
        val session = JudgeSession(listOf(tap(1000, 0.5)), sweep)
        assertTrue(session.advanceTo(1150.0).isEmpty())
        assertEquals(NoteState.PENDING, session.state(0))
        val events = session.advanceTo(1150.5)
        assertEquals(listOf(JudgeEvent.Judged(Judgment(0, 0, MISS, 1150.0, null))), events)
        assertTrue(session.isFinished)
    }

    @Test
    fun moveAndUpNeverHitATap() {
        val note = tap(1000, 0.5)
        val result = judge(listOf(note), down(800.0, 0.9, 0.2), move(1000.0, 0.5, y(1000)), up(1010.0, 0.5, y(1000)))
        assertEquals(listOf(MISS), result.grades())
    }

    @Test
    fun oneFingerHitsOnlyOneNote() {
        val a = tap(1000, 0.50)
        val b = tap(1000, 0.52)
        val result = judge(listOf(a, b), down(1000.0, 0.515, y(1000)))
        assertEquals(PERFECT, result.gradeOf(1))
        assertEquals(MISS, result.gradeOf(0))
    }

    @Test
    fun twoFingersHitTwoNotesAtTheSameTime() {
        val left = tap(1000, 0.3)
        val right = tap(1000, 0.7)
        val result = judge(listOf(left, right), downOn(left, 1000.0, id = 0), downOn(right, 1010.0, id = 1), up(1050.0, id = 0), up(1050.0, id = 1))
        assertEquals(PERFECT, result.gradeOf(0))
        assertEquals(PERFECT, result.gradeOf(1))
    }

    @Test
    fun earliestNoteIsHitFirst() {
        val first = tap(1000, 0.5)
        val second = tap(1100, 0.5)
        val result = judge(
            listOf(first, second),
            down(1060.0, 0.5, (y(1000) + y(1100)) / 2, id = 0),
            down(1100.0, 0.5, y(1100), id = 1),
        )
        assertEquals(GREAT, result.gradeOf(0))
        assertEquals(PERFECT, result.gradeOf(1))
    }

    // ---- 長按 ----

    @Test
    fun holdHeldToTheEndKeepsTheHeadGradeAndCountsAtTheEnd() {
        val note = hold(1000, 0.5, 1000)
        val session = JudgeSession(listOf(note), sweep)
        val pressed = session.onTouch(downOn(note, 1070.0))
        assertEquals(listOf(JudgeEvent.HoldPressed(0, GREAT, 70.0, 1070.0)), pressed)
        assertEquals(NoteState.ACTIVE, session.state(0))
        assertEquals(GREAT, session.activeHoldGrade(0))
        assertTrue(session.judgments.isEmpty())

        assertTrue(session.advanceTo(1999.0).isEmpty())
        val ended = session.advanceTo(2000.0)
        assertEquals(listOf(JudgeEvent.Judged(Judgment(0, 0, GREAT, 2000.0, 70.0))), ended)
        assertTrue(session.onTouch(up(2100.0)).isEmpty())
    }

    @Test
    fun holdReleasedBeforeTheBarDisappearsIsMiss() {
        val note = hold(1000, 0.5, 1000)
        val early = judge(listOf(note), downOn(note, 1000.0), up(1999.0))
        assertEquals(listOf(MISS), early.grades())
        assertEquals(1999.0, early.judgments.single().timeMs, 0.0)

        assertEquals(listOf(PERFECT), judge(listOf(note), downOn(note, 1000.0), up(2000.0)).grades())
    }

    @Test
    fun holdReleaseToleranceIsAParameter() {
        val note = hold(1000, 0.5, 1000)
        val lenient = JudgeConfig(holdReleaseToleranceMs = 100.0)
        assertEquals(listOf(PERFECT), judge(listOf(note), downOn(note, 1000.0), up(1900.0), config = lenient).grades())
        assertEquals(listOf(MISS), judge(listOf(note), downOn(note, 1000.0), up(1899.0), config = lenient).grades())
    }

    @Test
    fun holdNotPressedIsMiss() {
        assertEquals(listOf(MISS), judge(listOf(hold(1000, 0.5, 1000))).grades())
    }

    @Test
    fun holdAndTapAtTheSameTimeWithTwoFingers() {
        val held = hold(1000, 0.3, 1000)
        val tapped = tap(1500, 0.7)
        val result = judge(
            listOf(held, tapped),
            downOn(held, 1000.0, id = 0),
            downOn(tapped, 1500.0, id = 1),
            up(1520.0, id = 1),
            up(2050.0, id = 0),
        )
        // 長按在結束時才定，所以排在點擊後面（連擊照這個順序）
        assertEquals(listOf(1 to PERFECT, 0 to PERFECT), result.judgments.map { it.noteIndex to it.grade })
    }

    @Test
    fun twoHoldsReleasedSeparately() {
        val left = hold(1000, 0.3, 1000)
        val right = hold(1000, 0.7, 1000)
        val result = judge(
            listOf(left, right),
            downOn(left, 1000.0, id = 0),
            downOn(right, 1000.0, id = 1),
            up(1500.0, id = 1),
            up(2000.0, id = 0),
        )
        assertEquals(PERFECT, result.gradeOf(0))
        assertEquals(MISS, result.gradeOf(1))
    }

    // ---- 畫線 ----

    private val drawn = line(1000, 0.30, 1250L to 0.35, 1500L to 0.40, 1750L to 0.45)

    @Test
    fun lineFollowedToTheEndIsAllPerfect() {
        val result = judge(
            listOf(drawn),
            downOn(drawn, 1000.0),
            moveOn(drawn.points[0], 1240.0),
            moveOn(drawn.points[1], 1490.0),
            moveOn(drawn.points[2], 1740.0),
            up(1800.0),
        )
        assertEquals(listOf(PERFECT, PERFECT, PERFECT, PERFECT), result.grades())
        assertEquals(listOf(0, 1, 2, 3), result.judgments.map { it.pointIndex })
        assertEquals(listOf(1000.0, 1250.0, 1500.0, 1750.0), result.judgments.map { it.timeMs })
        assertEquals(drawn.unitCount, result.unitCount)
    }

    @Test
    fun liftingMidLineMissesTheRest() {
        val result = judge(
            listOf(drawn),
            downOn(drawn, 1030.0),
            moveOn(drawn.points[0], 1240.0),
            up(1400.0),
        )
        assertEquals(listOf(PERFECT, PERFECT, MISS, MISS), result.grades())
        assertEquals(listOf(1030.0, 1250.0, 1400.0, 1400.0), result.judgments.map { it.timeMs })
    }

    @Test
    fun strayingFromALinePointMissesOnlyThatPoint() {
        val result = judge(
            listOf(drawn),
            downOn(drawn, 1000.0),
            moveOn(drawn.points[0], 1240.0),
            move(1490.0, 0.9, 0.2),
            moveOn(drawn.points[2], 1740.0),
            up(1800.0),
        )
        assertEquals(listOf(PERFECT, PERFECT, MISS, PERFECT), result.grades())
    }

    @Test
    fun missingTheLineHeadMissesTheWholeLine() {
        val result = judge(listOf(drawn), down(1200.0, drawn.x, y(drawn.t)))
        assertEquals(listOf(MISS, MISS, MISS, MISS), result.grades())
        assertTrue(result.judgments.all { it.timeMs == 1150.0 })
    }

    @Test
    fun latePressJudgesLinePointsThatAlreadyPassed() {
        val quick = line(1000, 0.30, 1100L to 0.31, 1400L to 0.40)
        val result = judge(listOf(quick), downOn(quick, 1120.0), moveOn(quick.points[1], 1390.0), up(1450.0))
        assertEquals(listOf(GOOD, PERFECT, PERFECT), result.grades())
        assertEquals(1120.0, result.judgments[1].timeMs, 0.0)
    }

    // ---- 畫線在轉折點分成兩條 ----

    /** 第一條往下走到轉折點（2000 ms，y Y_BOT） */
    private val beforeTurn = line(1000, 0.30, 1500L to 0.40, 2000L to 0.50)

    private fun afterTurn(head: Long) = line(head, 0.50, 2500L to 0.60, 3000L to 0.70)

    private fun followBoth(second: LineNote, vararg extra: TouchEvent) = listOf(
        downOn(beforeTurn, 1000.0),
        moveOn(beforeTurn.points[0], 1490.0),
        moveOn(beforeTurn.points[1], 1990.0),
    ) + extra.toList() + listOf(
        moveOn(second.points[0], 2490.0),
        moveOn(second.points[1], 2990.0),
        up(3100.0),
    )

    @Test
    fun secondHalfOfASplitLineStartsWithTheFingerAlreadyOnIt() {
        for (head in listOf(2000L, 2125L)) {
            val second = afterTurn(head)
            val result = Judge.judge(listOf(beforeTurn, second), sweep, followBoth(second))
            assertEquals("head $head", List(6) { PERFECT }, result.grades())
            assertEquals(0.0, result.judgments.first { it.noteIndex == 1 && it.pointIndex == 0 }.offsetMs!!, 0.0)
        }
    }

    @Test
    fun slidingOntoTheSecondHeadLateIsGradedByTime() {
        val second = afterTurn(2125)
        val result = Judge.judge(
            listOf(beforeTurn, second),
            sweep,
            followBoth(second, move(2100.0, 0.9, 0.5), move(2200.0, second.x, y(second.t))),
        )
        assertEquals(GREAT, result.gradeOf(1, 0))
        assertEquals(75.0, result.judgments.first { it.noteIndex == 1 && it.pointIndex == 0 }.offsetMs!!, 1e-9)
    }

    @Test
    fun aFingerThatDidNotFollowTheFirstLineDoesNotStartTheSecond() {
        val second = afterTurn(2125)
        // 這根手指從 1800 就放在第二條的線頭上，但沒有跟第一條
        val result = judge(listOf(second), down(1800.0, second.x, y(second.t)), up(3100.0))
        assertEquals(listOf(MISS, MISS, MISS), result.grades())
    }

    @Test
    fun chainingEndsAfterTheWindow() {
        val far = line(2600, 0.50, 2700L to 0.55)
        val result = Judge.judge(
            listOf(beforeTurn, far),
            sweep,
            listOf(
                downOn(beforeTurn, 1000.0),
                moveOn(beforeTurn.points[0], 1490.0),
                moveOn(beforeTurn.points[1], 1990.0),
                move(2590.0, far.x, y(far.t)),
                up(2800.0),
            ),
        )
        assertEquals(listOf(PERFECT, PERFECT, PERFECT), result.judgments.filter { it.noteIndex == 0 }.map { it.grade })
        assertEquals(MISS, result.gradeOf(1, 0))
    }

    // ---- 暫停（CANCEL）與收尾 ----

    @Test
    fun cancelVoidsTheLineInProgressAndItIsJudgedAgainAfterRewind() {
        val session = JudgeSession(listOf(drawn), sweep)
        session.onTouch(downOn(drawn, 1000.0))
        session.onTouch(moveOn(drawn.points[0], 1240.0))
        session.advanceTo(1300.0)
        assertEquals(2, session.judgments.size)

        val cancelled = session.onTouch(TouchEvent(1300.0, 0, TouchAction.CANCEL, 0.0, 0.0))
        val voided = cancelled.single() as JudgeEvent.Voided
        assertEquals(0, voided.noteIndex)
        assertEquals(listOf(0, 1), voided.judgments.map { it.pointIndex })
        assertTrue(session.judgments.isEmpty())
        assertEquals(NoteState.PENDING, session.state(0))

        // 倒回 2 秒重播
        session.advanceTo(-700.0)
        session.onTouch(downOn(drawn, 1010.0))
        session.onTouch(moveOn(drawn.points[0], 1240.0))
        session.onTouch(moveOn(drawn.points[1], 1490.0))
        session.onTouch(moveOn(drawn.points[2], 1740.0))
        session.onTouch(up(1800.0))
        session.finish()
        assertEquals(listOf(PERFECT, PERFECT, PERFECT, PERFECT), session.judgments.map { it.grade })
    }

    @Test
    fun cancelAllReleasesHoldsWithoutMiss() {
        val note = hold(1000, 0.5, 1000)
        val session = JudgeSession(listOf(note), sweep)
        session.onTouch(downOn(note, 1000.0))
        val cancelled = session.cancelAll()
        assertEquals(listOf(JudgeEvent.Voided(0, emptyList())), cancelled)
        assertEquals(NoteState.PENDING, session.state(0))

        session.advanceTo(0.0)
        session.onTouch(downOn(note, 990.0))
        session.onTouch(up(2000.0))
        assertEquals(listOf(PERFECT), session.judgments.map { it.grade })
    }

    @Test
    fun finishSettlesEverything() {
        val notes = listOf(tap(1000, 0.3), hold(1000, 0.7, 2000), tap(5000, 0.5))
        val session = JudgeSession(notes, sweep)
        session.onTouch(downOn(notes[1], 1000.0, id = 1))
        session.finish()
        assertTrue(session.isFinished)
        assertEquals(listOf(0 to MISS, 1 to PERFECT, 2 to MISS), session.judgments.map { it.noteIndex to it.grade })
    }

    @Test
    fun everyUnitIsJudgedExactlyOnceAndTheResultIsRepeatable() {
        val notes = listOf(tap(1000, 0.2), hold(1500, 0.5, 500), drawn.copy(t = 3000, points = drawn.points.map { it.copy(t = it.t + 2000) }))
        val events = listOf(downOn(notes[0], 1010.0), up(1030.0), downOn(notes[1], 1490.0, id = 1), up(1800.0, id = 1))
        val first = Judge.judge(notes, sweep, events)
        assertEquals(first, Judge.judge(notes, sweep, events))
        assertEquals(first.unitCount, first.judgments.size)
        assertEquals(first.judgments.size, first.judgments.map { it.noteIndex to it.pointIndex }.toSet().size)
        assertEquals(listOf(PERFECT, MISS, MISS, MISS, MISS, MISS), first.grades())
    }

    @Test
    fun configRejectsInconsistentWindows() {
        assertThrows(IllegalArgumentException::class.java) { JudgeConfig(perfectMs = 120.0, greatMs = 100.0) }
        assertThrows(IllegalArgumentException::class.java) { JudgeConfig(goodMs = 90.0) }
        assertThrows(IllegalArgumentException::class.java) { JudgeConfig(hitRadius = 0.0) }
    }
}
