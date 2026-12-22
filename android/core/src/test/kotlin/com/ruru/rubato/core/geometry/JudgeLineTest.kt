package com.ruru.rubato.core.geometry

import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import com.ruru.rubato.core.chart.TapNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JudgeLineTest {
    /** data-model〈推算〉的判定線算例；範圍 0.18～0.82 是譜面自己存的（改成離邊 15% 之前的關卡），照用 */
    private val example = Sweep(periodMs = 2000, originMs = 30512, yTop = 0.18, yBot = 0.82, firstDir = SweepDirection.DOWN)

    @Test
    fun matchesDataModelExample() {
        assertEquals(0.18, example.yAt(30512L), EPS)
        assertEquals(0.50, example.yAt(31512L), EPS)
        assertEquals(0.82, example.yAt(32512L), EPS)
        assertEquals(0.66, example.yAt(33012L), EPS)
        assertEquals(0.50, example.yAt(29512L), EPS)
        // 起點之前往回推，逼近起點時接得上
        assertEquals(0.18, example.yAt(30511.999), 1e-5)
    }

    @Test
    fun directionAlternatesEachPass() {
        assertEquals(SweepDirection.DOWN, example.directionAt(30512.0))
        assertEquals(SweepDirection.UP, example.directionAt(32512.0))
        assertEquals(SweepDirection.UP, example.directionAt(29512.0))
        assertEquals(SweepDirection.DOWN, example.directionAt(27512.0))
        assertEquals(0L, example.passIndex(30512.0))
        assertEquals(-1L, example.passIndex(30511.0))
        assertEquals(32512L, example.passStartMs(1))
    }

    @Test
    fun firstPassCanGoUp() {
        val up = example.copy(firstDir = SweepDirection.UP)
        assertEquals(0.82, up.yAt(30512L), EPS)
        assertEquals(0.50, up.yAt(31512L), EPS)
        assertEquals(0.18, up.yAt(32512L), EPS)
    }

    @Test
    fun periodFromBpmAndBeats() {
        assertEquals(2000L, JudgeLine.periodMs(120.0, 4))
        assertEquals(1000L, JudgeLine.periodMs(120.0, 2))
        assertEquals(1412L, JudgeLine.periodMs(170.0, 4))
        assertEquals(Sweep(2000, 500, Geometry.Y_TOP, Geometry.Y_BOT, SweepDirection.DOWN), JudgeLine.sweepFor(120.0, 4, 500))
        assertThrows(IllegalArgumentException::class.java) { JudgeLine.periodMs(0.0, 4) }
        assertThrows(IllegalArgumentException::class.java) { JudgeLine.periodMs(120.0, 0) }
    }

    @Test
    fun picksTwoFourOrEightBeatsClosestToTwoSeconds() {
        // tech-analysis〈推算〉：120 → 4 拍、170 → 4 拍、估成 85 → 2 拍（實際速度一樣）
        assertEquals(4, JudgeLine.chooseBeatsPerPass(120.0))
        assertEquals(4, JudgeLine.chooseBeatsPerPass(170.0))
        assertEquals(2, JudgeLine.chooseBeatsPerPass(85.0))
        assertEquals(8, JudgeLine.chooseBeatsPerPass(200.0))
        assertEquals(2, JudgeLine.chooseBeatsPerPass(60.0))
        // 90 BPM：2 拍 1.333 秒、4 拍 2.667 秒一樣近，取拍數少的
        assertEquals(2, JudgeLine.chooseBeatsPerPass(90.0))
    }

    @Test
    fun notesAppearTPreBeforeTheirTime() {
        val note = TapNote(31512, 0.5, NoteSource.MANUAL)
        assertEquals(29512.0, note.appearMs(example), 0.0)
        assertEquals(29512.0, note.appearMs(example, TPre.ONE_PASS), 0.0)
        assertEquals(28512.0, note.appearMs(example, TPre.ONE_AND_HALF_PASSES), 0.0)
        assertEquals(27512.0, note.appearMs(example, TPre.TWO_PASSES), 0.0)

        assertEquals(0.0, note.approachProgress(example, 29000.0), 0.0)
        assertEquals(0.0, note.approachProgress(example, 29512.0), 0.0)
        assertEquals(0.5, note.approachProgress(example, 30512.0), 0.0)
        assertEquals(1.0, note.approachProgress(example, 31512.0), 0.0)
        assertEquals(1.0, note.approachProgress(example, 32000.0), 0.0)
    }

    @Test
    fun noteHeightsComeFromTheirTime() {
        val note = TapNote(31512, 0.5, NoteSource.MANUAL)
        assertEquals(0.5, note.headY(example), EPS)
        assertEquals(0.66, LinePoint(33012, 0.3).y(example), EPS)
        assertTrue(note.isInCurrentPass(example, 30600.0))
        assertFalse(note.isInCurrentPass(example, 30000.0))
    }

    @Test
    fun sharedGeometryConstants() {
        assertEquals(Geometry.X_MIN, Geometry.NOTE_RADIUS / Geometry.ASPECT + Geometry.EDGE_MARGIN, 0.0005)
        assertEquals(1.0 - Geometry.X_MIN, Geometry.X_MAX, EPS)
        // 判定線範圍上下對稱，離邊多少只看 SWEEP_EDGE 一個值
        assertEquals(Geometry.SWEEP_EDGE, Geometry.Y_TOP, EPS)
        assertEquals(1.0 - Geometry.SWEEP_EDGE, Geometry.Y_BOT, EPS)
        assertEquals(0.078, Geometry.HIT_RADIUS, EPS)
        assertEquals(TPre.ONE_PASS, Geometry.DEFAULT_T_PRE)
        // x 的差要乘 16/9 才是高度單位
        assertEquals(1.0, Geometry.distance(0.0, 0.0, 0.5625, 0.0), EPS)
        assertEquals(0.5, Geometry.distance(0.3, 0.2, 0.3, 0.7), EPS)
    }

    @Test
    fun pauseKeyAreaKeepsHitCirclesAway() {
        // 暫停鍵的範圍蓋得住 48 dp 的暫停鍵（離遊玩區左上 8 dp、6 dp），遊玩區最矮算 360 dp
        assertTrue(56.0 / (360.0 * Geometry.ASPECT) <= Geometry.PAUSE_RIGHT)
        assertTrue(54.0 / 360.0 <= Geometry.PAUSE_BOTTOM + EPS)
        // 和暫停鍵下緣同高：圓心要在暫停鍵右邊一個按的範圍以外
        val level = Geometry.PAUSE_BOTTOM
        val clear = Geometry.pauseClearX(level)
        assertEquals(Geometry.PAUSE_RIGHT + Geometry.HIT_RADIUS / Geometry.ASPECT, clear, EPS)
        assertTrue(Geometry.touchesPause(clear - 0.001, level))
        assertFalse(Geometry.touchesPause(clear, level))
        assertTrue(Geometry.touchesPause(Geometry.X_MIN, 0.0))
        // 靠近右下角：圓剛好碰到角
        val y = Geometry.PAUSE_BOTTOM + 0.05
        assertEquals(Geometry.HIT_RADIUS, Geometry.distance(Geometry.pauseClearX(y), y, Geometry.PAUSE_RIGHT, Geometry.PAUSE_BOTTOM), EPS)
        // 往下離開一個按的範圍就碰不到，最左邊也可以
        val below = Geometry.PAUSE_BOTTOM + Geometry.HIT_RADIUS + 1e-6
        assertEquals(0.0, Geometry.pauseClearX(below), 0.0)
        assertFalse(Geometry.touchesPause(Geometry.X_MIN, below))
    }

    private companion object {
        const val EPS = 1e-9
    }
}
