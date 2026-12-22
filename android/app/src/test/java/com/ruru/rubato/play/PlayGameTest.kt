package com.ruru.rubato.play

import com.ruru.rubato.core.chart.AnalyzedSpan
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.Density
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.chart.Timing
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.TPre
import com.ruru.rubato.core.geometry.yAt
import com.ruru.rubato.core.judge.Grade
import com.ruru.rubato.core.judge.Judge
import com.ruru.rubato.core.judge.JudgeConfig
import com.ruru.rubato.core.judge.NoteState
import com.ruru.rubato.core.judge.TouchAction
import com.ruru.rubato.core.judge.TouchEvent
import com.ruru.rubato.core.score.ScoreSummary
import com.ruru.rubato.core.score.ScoreTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayGameTest {
    private val sweep = Sweep(2_000, 0, Geometry.Y_TOP, Geometry.Y_BOT, SweepDirection.DOWN)

    private fun game(vararg notes: Note, compensationMs: Double = 0.0) = PlayGame(
        chart = Chart(
            geometryVersion = Geometry.VERSION,
            timing = Timing(120.0, false, emptyList(), emptyList()),
            sweep = sweep,
            density = Density(1.0, notes.size),
            analyzed = listOf(AnalyzedSpan(0, 20_000, "test", 1)),
            notes = notes.toList(),
        ),
        rangeStartMs = 0,
        rangeEndMs = 20_000,
        judgeConfig = JudgeConfig(),
        tPre = TPre.ONE_PASS,
        compensationMs = compensationMs,
    ).also { it.start() }

    private fun touch(t: Double, action: TouchAction, x: Double, noteT: Long, id: Int = 0) =
        TouchEvent(t, id, action, x, sweep.yAt(noteT))

    @Test
    fun aTapOnTimeScoresAndRingsTheHitSound() {
        val game = game(TapNote(1_000, 0.3), TapNote(3_000, 0.7))
        val cues = PlayGame.HitCount()
        game.onTouch(listOf(touch(1_010.0, TouchAction.DOWN, 0.3, 1_000)), cues)
        assertEquals(1, cues.normal)
        val frame = PlayGame.Frame(2)
        game.snapshot(frame, 1_050.0)
        assertEquals(500_000L, frame.score)
        assertEquals(1, frame.combo)
        assertTrue(frame.effects.single().showText)
        assertEquals(Grade.PERFECT, frame.effects.single().grade)
    }

    @Test
    fun effectsAreOnTheSongTimelineIncludingTheCompensation() {
        val game = game(TapNote(1_000, 0.3), compensationMs = 80.0)
        game.onTouch(listOf(touch(1_000.0, TouchAction.DOWN, 0.3, 1_000)), PlayGame.HitCount())
        val frame = PlayGame.Frame(1)
        game.snapshot(frame, 1_100.0)
        assertEquals(1_080.0, frame.effects.single().bornMs, 0.0)
    }

    @Test
    fun aMissIsDecidedWhenTimePassesAndDoesNotRing() {
        val game = game(TapNote(1_000, 0.3))
        val cues = PlayGame.HitCount()
        game.advance({ 1_200.0 }, cues)
        assertEquals(0, cues.normal)
        val frame = PlayGame.Frame(1)
        game.snapshot(frame, 1_200.0)
        assertEquals(Grade.MISS, frame.effects.single().grade)
        assertTrue(frame.effects.single().fadeRadius > 0)
    }

    @Test
    fun aHoldPressedWhenPausedIsJudgedAgainAfterTheRewind() {
        val hold = HoldNote(5_000, 0.3, 2_000)
        val game = game(hold)
        val cues = PlayGame.HitCount()
        game.onTouch(listOf(touch(5_000.0, TouchAction.DOWN, 0.3, 5_000)), cues)
        assertEquals(1, cues.normal)
        game.advance({ 6_000.0 }, cues)

        val active = game.pause()
        assertEquals(listOf(5_000L), active)
        val from = ResumeRule.resumeFromMs(6_000.0, sweep.periodMs, TPre.ONE_PASS, active, game.leadStartMs)
        assertEquals(3_000.0, from, 0.0)
        game.resume(from, 6_000.0)

        game.advance({ 4_990.0 }, cues)
        val frame = PlayGame.Frame(1)
        game.snapshot(frame, 4_990.0)
        assertEquals(0, frame.combo)
        assertTrue("no Miss after the rewind", frame.effects.none { it.grade == Grade.MISS })

        game.onTouch(listOf(touch(5_020.0, TouchAction.DOWN, 0.3, 5_000)), cues)
        game.advance({ 7_100.0 }, cues)
        val summary = game.finish()
        assertEquals(1, summary.perfect)
        assertEquals(0, summary.miss)
    }

    @Test
    fun withoutTheRewindTheVoidedHoldWouldBeAMiss() {
        val game = game(HoldNote(5_000, 0.3, 2_000))
        game.onTouch(listOf(touch(5_000.0, TouchAction.DOWN, 0.3, 5_000)), PlayGame.HitCount())
        game.pause()
        game.resume(6_000.0, 6_000.0)
        game.advance({ 6_100.0 }, PlayGame.HitCount())
        assertEquals(1, game.finish().miss)
    }

    @Test
    fun touchesWhilePausedAreIgnored() {
        val game = game(TapNote(1_000, 0.3))
        game.pause()
        val cues = PlayGame.HitCount()
        game.onTouch(listOf(touch(1_000.0, TouchAction.DOWN, 0.3, 1_000)), cues)
        assertEquals(0, cues.normal)
        assertFalse(game.isRunning)
    }

    @Test
    fun aHoldShowsItsHeadGradeOnlyWhenItEnds() {
        val game = game(HoldNote(1_000, 0.3, 1_000))
        val cues = PlayGame.HitCount()
        game.onTouch(listOf(touch(1_070.0, TouchAction.DOWN, 0.3, 1_000)), cues)
        assertEquals("the hit sound still rings on the press", 1, cues.normal)
        game.advance({ 1_500.0 }, cues)
        val frame = PlayGame.Frame(1)
        game.snapshot(frame, 1_500.0)
        assertEquals(NoteState.ACTIVE, frame.states[0])
        assertTrue(frame.effects.isEmpty())
        assertEquals(0, frame.combo)
        assertEquals(0L, frame.score)

        game.advance({ 2_050.0 }, cues)
        assertEquals(1, cues.normal)
        game.snapshot(frame, 2_050.0)
        assertEquals(NoteState.DONE, frame.states[0])
        val effect = frame.effects.single()
        assertEquals(Grade.GREAT, effect.grade)
        assertTrue(effect.showText && effect.burst)
        assertEquals(0.3, effect.x, 0.0)
        assertEquals(sweep.yAt(1_000), effect.y, 1e-9)
        assertEquals(2_000.0, effect.bornMs, 0.0)
        assertEquals(1, frame.combo)
        assertEquals(700_000L, frame.score)
    }

    @Test
    fun releasingAHoldEarlyShowsMissRightAway() {
        val game = game(HoldNote(1_000, 0.3, 1_000))
        game.onTouch(listOf(touch(1_000.0, TouchAction.DOWN, 0.3, 1_000)), PlayGame.HitCount())
        game.onTouch(listOf(touch(1_400.0, TouchAction.UP, 0.3, 1_000)), PlayGame.HitCount())
        val frame = PlayGame.Frame(1)
        game.snapshot(frame, 1_400.0)
        assertEquals(NoteState.DONE, frame.states[0])
        val effect = frame.effects.single()
        assertEquals(Grade.MISS, effect.grade)
        assertTrue(effect.showText && effect.fadeRadius > 0 && !effect.burst)
        assertEquals(1_400.0, effect.bornMs, 0.0)
        assertEquals(0, frame.combo)
    }

    @Test
    fun aLineStaysOnScreenWithoutTextUntilItsLastPoint() {
        val line = LineNote(1_000, 0.5, listOf(LinePoint(1_200, 0.55), LinePoint(1_400, 0.6)))
        val game = game(line)
        val cues = PlayGame.HitCount()
        game.onTouch(listOf(touch(1_070.0, TouchAction.DOWN, 0.5, 1_000)), cues)
        game.onTouch(listOf(touch(1_190.0, TouchAction.MOVE, 0.55, 1_200)), cues)
        game.advance({ 1_250.0 }, cues)
        val frame = PlayGame.Frame(1)
        game.snapshot(frame, 1_250.0)
        assertEquals(NoteState.ACTIVE, frame.states[0])
        assertTrue(frame.effects.isEmpty())
        assertEquals(0, frame.combo)
        assertEquals(0L, frame.score)

        game.onTouch(listOf(touch(1_390.0, TouchAction.MOVE, 0.6, 1_400)), cues)
        game.advance({ 1_450.0 }, cues)
        assertEquals(1, cues.normal)
        assertEquals(2, cues.soft)
        game.snapshot(frame, 1_450.0)
        assertEquals(NoteState.DONE, frame.states[0])
        val effect = frame.effects.single()
        assertEquals("the head's grade", Grade.GREAT, effect.grade)
        assertTrue(effect.showText && effect.burst)
        assertEquals(0.6, effect.x, 0.0)
        assertEquals(sweep.yAt(1_400), effect.y, 1e-9)
        assertEquals(1_400.0, effect.bornMs, 0.0)
        assertEquals(3, frame.combo)
        assertEquals(900_000L, frame.score)
    }

    @Test
    fun liftingOffALineShowsOneMissTextForTheRest() {
        val line = LineNote(1_000, 0.5, listOf(LinePoint(1_200, 0.55), LinePoint(1_400, 0.6), LinePoint(1_600, 0.65)))
        val game = game(line)
        game.onTouch(listOf(touch(1_000.0, TouchAction.DOWN, 0.5, 1_000)), PlayGame.HitCount())
        game.onTouch(listOf(touch(1_100.0, TouchAction.UP, 0.5, 1_000)), PlayGame.HitCount())
        val frame = PlayGame.Frame(1)
        game.snapshot(frame, 1_100.0)
        assertEquals(NoteState.DONE, frame.states[0])
        val misses = frame.effects.filter { it.grade == Grade.MISS }
        assertEquals(3, misses.size)
        assertEquals(1, misses.count { it.showText })
        assertTrue(frame.effects.none { it.burst })
        assertEquals(0, frame.combo)
        assertEquals(250_000L, frame.score)
    }

    @Test
    fun aSplitLineSettlesEachHalfWhenThatHalfEnds() {
        val first = LineNote(1_000, 0.3, listOf(LinePoint(1_500, 0.4), LinePoint(2_000, 0.5)))
        val second = LineNote(2_000, 0.5, listOf(LinePoint(2_500, 0.6), LinePoint(3_000, 0.7)))
        val game = game(first, second)
        val cues = PlayGame.HitCount()
        val frame = PlayGame.Frame(2)
        game.onTouch(listOf(touch(1_000.0, TouchAction.DOWN, 0.3, 1_000)), cues)
        game.onTouch(listOf(touch(1_490.0, TouchAction.MOVE, 0.4, 1_500)), cues)
        game.onTouch(listOf(touch(1_990.0, TouchAction.MOVE, 0.5, 2_000)), cues)
        game.advance({ 2_050.0 }, cues)
        game.snapshot(frame, 2_050.0)
        assertEquals(NoteState.DONE, frame.states[0])
        assertEquals(NoteState.ACTIVE, frame.states[1])
        assertEquals(listOf(0), frame.effects.map { it.noteIndex })
        assertEquals(3, frame.combo)

        game.onTouch(listOf(touch(2_490.0, TouchAction.MOVE, 0.6, 2_500)), cues)
        game.onTouch(listOf(touch(2_990.0, TouchAction.MOVE, 0.7, 3_000)), cues)
        game.advance({ 3_050.0 }, cues)
        game.snapshot(frame, 3_050.0)
        assertEquals(NoteState.DONE, frame.states[1])
        assertEquals(Grade.PERFECT, frame.effects.single { it.noteIndex == 1 }.grade)
        assertEquals(6, frame.combo)
        assertEquals(2, cues.normal)
        assertEquals(4, cues.soft)
    }

    /**
     * 分數、各判定次數照判定定下來的順序算，和 [Judge] 直接算的一樣（修正 G 前後不變）；
     * 最大連擊照畫面顯示的順序算（PM 2026-12-22）。
     * 這一段有長按、提早放開、畫線跟丟一個點、畫線途中漏掉的點擊。
     */
    @Test
    fun theResultIsExactlyWhatTheJudgeComputes() {
        val tapA = TapNote(500, 0.2)
        val hold = HoldNote(800, 0.8, 600)
        val line = LineNote(1_000, 0.5, listOf(LinePoint(1_200, 0.55), LinePoint(1_400, 0.6), LinePoint(1_600, 0.65)))
        val missed = TapNote(1_300, 0.1)
        val shortHold = HoldNote(2_500, 0.3, 800)
        val tapB = TapNote(3_500, 0.4)
        val events = listOf(
            touch(520.0, TouchAction.DOWN, 0.2, 500),
            touch(560.0, TouchAction.UP, 0.2, 500),
            touch(880.0, TouchAction.DOWN, 0.8, 800, id = 1),
            touch(1_000.0, TouchAction.DOWN, 0.5, 1_000),
            touch(1_190.0, TouchAction.MOVE, 0.55, 1_200),
            touch(1_390.0, TouchAction.MOVE, 0.9, 1_400),
            touch(1_500.0, TouchAction.UP, 0.8, 800, id = 1),
            touch(1_590.0, TouchAction.MOVE, 0.65, 1_600),
            touch(1_700.0, TouchAction.UP, 0.65, 1_600),
            touch(2_500.0, TouchAction.DOWN, 0.3, 2_500, id = 2),
            touch(2_900.0, TouchAction.UP, 0.3, 2_500, id = 2),
            touch(3_620.0, TouchAction.DOWN, 0.4, 3_500, id = 3),
            touch(3_660.0, TouchAction.UP, 0.4, 3_500, id = 3),
        )
        val game = game(tapA, hold, line, missed, shortHold, tapB)
        var frameTime = 0.0
        for (event in events) {
            while (frameTime + 16 <= event.timeMs) {
                frameTime += 16
                game.advance({ frameTime }, PlayGame.HitCount())
            }
            game.onTouch(listOf(event), PlayGame.HitCount())
        }
        val summary = game.finish()

        val judged = Judge.judge(game.notes, sweep, events, game.judgeConfig)
        val inJudgeOrder = ScoreTracker.of(judged.judgments.map { it.grade }, judged.unitCount).summary()
        assertEquals(inJudgeOrder.copy(maxCombo = summary.maxCombo), summary)
        assertEquals(ScoreSummary(555_555, summary.rank, summary.maxCombo, 4, 1, 1, 3), summary)
        // 顯示的順序：A P、長按 G（1400 結束）、漏掉的點擊 M（1450）、畫線 P P M P（1600 走完）、短長按 M、B Good
        assertEquals(2, summary.maxCombo)
        assertEquals("judge order would give 4", 4, inJudgeOrder.maxCombo)
    }

    @Test
    fun theMaxComboFollowsWhatTheScreenShowed() {
        val line = LineNote(1_000, 0.5, listOf(LinePoint(1_200, 0.55), LinePoint(1_400, 0.6), LinePoint(1_600, 0.65)))
        val game = game(line, TapNote(1_300, 0.1))
        val cues = PlayGame.HitCount()
        game.onTouch(listOf(touch(1_000.0, TouchAction.DOWN, 0.5, 1_000)), cues)
        game.onTouch(listOf(touch(1_190.0, TouchAction.MOVE, 0.55, 1_200)), cues)
        game.onTouch(listOf(touch(1_390.0, TouchAction.MOVE, 0.6, 1_400)), cues)
        game.onTouch(listOf(touch(1_590.0, TouchAction.MOVE, 0.65, 1_600)), cues)
        game.advance({ 1_650.0 }, cues)
        val frame = PlayGame.Frame(2)
        game.snapshot(frame, 1_650.0)
        assertEquals("the line's four units are shown together after the tap's Miss", 4, frame.combo)
        assertEquals(4, game.summary().maxCombo)
        val summary = game.finish()
        assertEquals("same as the screen, not the judge order (P P P, tap Miss, P = 3)", 4, summary.maxCombo)
        assertEquals(4, summary.perfect)
        assertEquals(1, summary.miss)
    }

    @Test
    fun restartClearsTheScore() {
        val game = game(TapNote(1_000, 0.3))
        game.onTouch(listOf(touch(1_000.0, TouchAction.DOWN, 0.3, 1_000)), PlayGame.HitCount())
        game.restart()
        assertEquals(0L, game.summary().score)
        assertFalse(game.isRunning)
    }

    @Test
    fun leadInStartsOnePassPlusOneSecondBeforeTheRange() {
        assertEquals(-3_000.0, game(TapNote(1_000, 0.3)).leadStartMs, 0.0)
    }
}
