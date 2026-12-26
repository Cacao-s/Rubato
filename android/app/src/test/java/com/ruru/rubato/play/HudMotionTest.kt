package com.ruru.rubato.play

import org.junit.Assert.assertEquals
import org.junit.Test

class HudMotionTest {
    @Test
    fun theScoreRollsToTheNewValueIn150Ms() {
        val roll = ScoreRoll()
        assertEquals(0, roll.shown(1000, 0.0, running = true))
        assertEquals(500, roll.shown(1000, 75.0, running = true))
        assertEquals(1000, roll.shown(1000, 150.0, running = true))
    }

    @Test
    fun aSecondHitRollsOnFromWhatIsShown() {
        val roll = ScoreRoll()
        roll.shown(1000, 0.0, running = true)
        assertEquals(500, roll.shown(2000, 75.0, running = true))
        assertEquals(1250, roll.shown(2000, 150.0, running = true))
        assertEquals(2000, roll.shown(2000, 225.0, running = true))
    }

    /** 暫停的畫面停在那一格，不能停在滾到一半的分數，那和 S6 寫的分數不一樣 */
    @Test
    fun aPausedScreenShowsTheRealScore() {
        val roll = ScoreRoll()
        roll.shown(1000, 0.0, running = true)
        assertEquals(1000, roll.shown(1000, 10.0, running = false))
    }

    @Test
    fun restartingGoesStraightToZero() {
        val roll = ScoreRoll()
        roll.shown(1000, 0.0, running = true)
        assertEquals(0, roll.shown(0, -2000.0, running = true))
    }

    @Test
    fun aLostComboFadesOutIn200Ms() {
        val fade = ComboFade()
        fade.update(12, 1000.0)
        assertEquals(12 to 1f, fade.count to fade.alpha)
        fade.update(0, 1010.0)
        assertEquals(12 to 1f, fade.count to fade.alpha)
        fade.update(0, 1110.0)
        assertEquals(12 to 0.5f, fade.count to fade.alpha)
        fade.update(0, 1211.0)
        assertEquals(0, fade.count)
    }

    @Test
    fun rewindingAfterAPauseDoesNotFade() {
        val fade = ComboFade()
        fade.update(12, 5000.0)
        fade.update(0, 3000.0)
        assertEquals(0, fade.count)
    }

    /** 斷了 12 連擊就按暫停、倒回去再玩過同一個時間：那 12 不能再閃一次 */
    @Test
    fun aFadeCutByARewindDoesNotComeBack() {
        val fade = ComboFade()
        fade.update(12, 5000.0)
        fade.update(0, 5010.0)
        fade.update(0, 3000.0)
        assertEquals(0, fade.count)
        fade.update(0, 5050.0)
        assertEquals(0, fade.count)
    }

    @Test
    fun aComboOfOneIsNotShown() {
        val fade = ComboFade()
        fade.update(1, 0.0)
        assertEquals(0, fade.count)
        fade.update(0, 10.0)
        assertEquals(0, fade.count)
    }
}
