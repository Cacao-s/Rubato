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
import com.ruru.rubato.core.judge.JudgeConfig
import com.ruru.rubato.core.judge.TouchAction
import com.ruru.rubato.core.judge.TouchEvent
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
    fun linePointsRingSoftlyAndShowOnlyTheLatestText() {
        val line = LineNote(1_000, 0.5, listOf(LinePoint(1_200, 0.55), LinePoint(1_400, 0.6)))
        val game = game(line)
        val cues = PlayGame.HitCount()
        game.onTouch(listOf(touch(1_000.0, TouchAction.DOWN, 0.5, 1_000)), cues)
        game.onTouch(listOf(touch(1_190.0, TouchAction.MOVE, 0.55, 1_200)), cues)
        game.advance({ 1_250.0 }, cues)
        game.onTouch(listOf(touch(1_390.0, TouchAction.MOVE, 0.6, 1_400)), cues)
        game.advance({ 1_450.0 }, cues)
        assertEquals(1, cues.normal)
        assertEquals(2, cues.soft)
        val frame = PlayGame.Frame(1)
        game.snapshot(frame, 1_450.0)
        assertEquals(1, frame.effects.count { it.showText })
        assertEquals(3, frame.combo)
    }

    @Test
    fun liftingOffALineShowsOneMissTextForTheRest() {
        val line = LineNote(1_000, 0.5, listOf(LinePoint(1_200, 0.55), LinePoint(1_400, 0.6), LinePoint(1_600, 0.65)))
        val game = game(line)
        game.onTouch(listOf(touch(1_000.0, TouchAction.DOWN, 0.5, 1_000)), PlayGame.HitCount())
        game.onTouch(listOf(touch(1_100.0, TouchAction.UP, 0.5, 1_000)), PlayGame.HitCount())
        val frame = PlayGame.Frame(1)
        game.snapshot(frame, 1_100.0)
        val misses = frame.effects.filter { it.grade == Grade.MISS }
        assertEquals(3, misses.size)
        assertEquals(1, misses.count { it.showText })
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
