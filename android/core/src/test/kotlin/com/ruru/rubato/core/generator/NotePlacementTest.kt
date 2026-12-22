package com.ruru.rubato.core.generator

import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.NoteKind
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.yAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** WD-07、WD-09 的硬條件：邊緣、遮擋、點擊可以疊一點、同時數 */
class NotePlacementTest {
    /** 起點 0 往下掃，一趟 2 秒：t 的高度 ＝ Y_TOP ＋ (Y_BOT − Y_TOP) × t ÷ 2000（第一趟；離邊 15% 時每 200 ms 走 0.07） */
    private val sweep = Sweep(periodMs = 2_000, originMs = 0, yTop = Geometry.Y_TOP, yBot = Geometry.Y_BOT, firstDir = SweepDirection.DOWN)
    private val placement = NotePlacement(sweep)

    private fun tap(t: Long, x: Double) = TapNote(t, x, NoteSource.MANUAL)

    @Test
    fun targetsMustStayInsideTheEdges() {
        assertEquals(PlacementProblem.OUT_OF_BOUNDS, placement.check(tap(500, 0.02), emptyList()).problem)
        assertTrue(placement.check(tap(500, Geometry.X_MIN), emptyList()).ok)
        val line = LineNote(500, 0.5, listOf(LinePoint(600, 0.7), LinePoint(700, 0.99)), NoteSource.MANUAL)
        assertEquals(PlacementProblem.OUT_OF_BOUNDS, placement.check(line, emptyList()).problem)
        assertEquals(Geometry.X_MAX, NotePlacement.clampX(1.2), 0.0)
        // 長條本身可以超出畫面：長按到下一趟，長條在下緣外面也沒關係
        assertTrue(placement.check(HoldNote(1_500, 0.5, 3_000, NoteSource.MANUAL), emptyList()).ok)
    }

    @Test
    fun targetsMustStayClearOfThePauseKey() {
        // t 0：判定線在最上面，左上角暫停鍵旁邊放不下（使用者 2026-12-22：暫停鍵不能被節奏點蓋住）
        val clear = Geometry.pauseClearX(sweep.yAt(0L))
        assertEquals(PlacementProblem.OUT_OF_BOUNDS, placement.check(tap(0, Geometry.X_MIN), emptyList()).problem)
        assertEquals(PlacementProblem.OUT_OF_BOUNDS, placement.check(HoldNote(0, 0.1, 500, NoteSource.MANUAL), emptyList()).problem)
        assertTrue(placement.check(tap(0, clear), emptyList()).ok)
        // 往下走開了就可以放到最左邊
        assertTrue(placement.check(tap(500, Geometry.X_MIN), emptyList()).ok)
        // 畫線：往上掃回最上面時，最後一個點落在暫停鍵旁邊也不行
        val upLine = LineNote(3_700, 0.3, listOf(LinePoint(3_850, 0.25), LinePoint(4_000, Geometry.X_MIN)), NoteSource.MANUAL)
        assertEquals(PlacementProblem.OUT_OF_BOUNDS, placement.check(upLine, emptyList()).problem)
        // 長條經過暫停鍵沒關係：頭在下面、往上的長條穿過左上角
        assertTrue(placement.check(HoldNote(3_400, Geometry.X_MIN, 1_000, NoteSource.MANUAL), emptyList()).ok)
    }

    @Test
    fun clearOfPausePushesTargetsRightInsteadOfRejecting() {
        val clear = Geometry.pauseClearX(sweep.yAt(0L))
        val pushed = placement.clearOfPause(tap(0, Geometry.X_MIN))
        assertTrue("${pushed.x}", pushed.x >= clear && pushed.x < clear + 0.001)
        assertTrue(placement.check(pushed, emptyList()).ok)
        // 沒碰到的原樣回傳
        val low = tap(500, Geometry.X_MIN)
        assertSame(low, placement.clearOfPause(low))
        // 畫線每個點各自推，沒碰到的點不動
        val line = LineNote(3_700, 0.3, listOf(LinePoint(3_850, 0.25), LinePoint(4_000, Geometry.X_MIN)), NoteSource.MANUAL)
        val cleared = placement.clearOfPause(line)
        assertEquals(0.3, cleared.x, 0.0)
        assertEquals(0.25, cleared.points[0].x, 0.0)
        assertFalse(Geometry.touchesPause(cleared.points[1].x, sweep.yAt(4_000L)))
        assertTrue(placement.inBounds(cleared))
    }

    @Test
    fun generatorNeverPlacesOnThePauseKey() {
        val placer = Placer(placement, PlacementConfig())
        // 音高要它放最左邊：最上面那一刻只能放到暫停鍵右邊
        val top = placer.best(NoteSpec(0, NoteKind.TAP, 0.8, targetX = doubleArrayOf(0.0)))!!
        assertFalse("${top.x}", Geometry.touchesPause(top.x, sweep.yAt(0L)))
        // 往下走開的地方，同樣靠左就放得到更左邊
        val lower = placer.best(NoteSpec(500, NoteKind.TAP, 0.8, targetX = doubleArrayOf(0.0)))!!
        assertTrue("${lower.x} < ${top.x}", lower.x < top.x)
        // 未啟用的候選（不管衝突、只守邊界）也一樣
        val candidate = placer.best(NoteSpec(4_000, NoteKind.TAP, 0.3, targetX = doubleArrayOf(0.0)), requireFit = false)!!
        assertFalse("${candidate.x}", Geometry.touchesPause(candidate.x, sweep.yAt(4_000L)))
    }

    @Test
    fun tapsMayOverlapALittle() {
        // 同一時間、同一高度：圓心距離要 ≥ 2r × (1 − ε) ＝ 0.09（高度單位），x 差 × 16/9
        val base = tap(500, 0.5)
        assertTrue(placement.check(tap(500, 0.56), listOf(base)).ok)
        val tooClose = placement.check(tap(500, 0.55), listOf(base))
        assertEquals(PlacementProblem.TOO_CLOSE, tooClose.problem)
        assertEquals(listOf(base), tooClose.blockers)
        // 已經判定完的點不算：前一趟的同一個位置
        assertTrue(placement.check(tap(2_500, 0.5), listOf(tap(500, 0.5))).ok)
    }

    @Test
    fun holdBarsMustNotCoverNotesToPress() {
        // 0 ms 的長按往下 1 秒（半趟）：長條從上緣到 0.50
        val hold = HoldNote(0, 0.5, 1_000, NoteSource.MANUAL)
        val onBar = tap(500, 0.5)
        val covered = placement.check(onBar, listOf(hold))
        assertEquals(PlacementProblem.COVERED_BY_LONG, covered.problem)
        assertEquals(listOf(hold), covered.blockers)
        assertEquals(PlacementProblem.COVERS_OTHERS, placement.check(hold, listOf(onBar)).problem)
        // 旁邊一點就沒擋到
        assertTrue(placement.check(tap(500, 0.62), listOf(hold)).ok)
        // 下一趟往上掃回來、長條還在畫面上時出現的點也算
        val nextPass = tap(2_900, 0.5)
        assertEquals(PlacementProblem.COVERED_BY_LONG, placement.check(nextPass, listOf(hold)).problem)
        // 長按結束後才出現的點就沒關係
        assertTrue(placement.check(tap(3_100, 0.5), listOf(hold)).ok)
    }

    @Test
    fun linesMustNotCoverNotesToPress() {
        val line = LineNote(0, 0.3, listOf(LinePoint(250, 0.4), LinePoint(500, 0.5)), NoteSource.MANUAL)
        // 第一段連線經過 t 125 的高度、x 0.35
        assertEquals(PlacementProblem.COVERED_BY_LONG, placement.check(tap(125, 0.35), listOf(line)).problem)
        assertTrue(placement.check(tap(125, 0.7), listOf(line)).ok)
    }

    @Test
    fun simultaneousLimitCountsPressesAndHeldNotes() {
        val pair = listOf(tap(1_000, 0.2), tap(1_000, 0.8))
        val third = tap(1_020, 0.5)
        val crowded = placement.check(third, pair, maxSimultaneous = 2)
        assertEquals(PlacementProblem.TOO_MANY_SIMULTANEOUS, crowded.problem)
        assertEquals(pair, crowded.blockers)
        assertTrue(placement.check(third, pair, maxSimultaneous = 10).ok)
        // 按著的長按也算一個
        val hold = HoldNote(0, 0.2, 2_000, NoteSource.MANUAL)
        assertFalse(placement.check(tap(1_500, 0.8), listOf(hold, tap(1_500, 0.5)), maxSimultaneous = 2).ok)
        assertTrue(placement.check(tap(1_500, 0.8), listOf(hold), maxSimultaneous = 2).ok)
    }

    @Test
    fun flatLinesAreRejectedWithTheirOwnProblem() {
        // 200 ms ＝ 高度 0.07：x 差 0.4 約 6°，太平
        val flat = LineNote(500, 0.2, listOf(LinePoint(700, 0.6)), NoteSource.MANUAL)
        val check = placement.check(flat, emptyList())
        assertEquals(PlacementProblem.LINE_TOO_FLAT, check.problem)
        assertTrue(placement.isTooFlat(flat))
        // 斜的、直的可以
        assertTrue(placement.check(LineNote(500, 0.2, listOf(LinePoint(700, 0.25)), NoteSource.MANUAL), emptyList()).ok)
        assertTrue(placement.check(LineNote(500, 0.2, listOf(LinePoint(700, 0.2)), NoteSource.MANUAL), emptyList()).ok)
        // 點擊、長按沒有這條
        assertFalse(placement.isTooFlat(tap(500, 0.5)))
        // 超出邊緣比太平先回報
        val outAndFlat = LineNote(500, 0.2, listOf(LinePoint(700, 0.99)), NoteSource.MANUAL)
        assertEquals(PlacementProblem.OUT_OF_BOUNDS, placement.check(outAndFlat, emptyList()).problem)
    }
}
