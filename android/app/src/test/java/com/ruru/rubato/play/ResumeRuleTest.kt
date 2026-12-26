package com.ruru.rubato.play

import com.ruru.rubato.core.geometry.TPre
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumeRuleTest {
    @Test
    fun rewindsOnePassWhenThatIsAtLeastTwoSeconds() {
        assertEquals(7_500.0, ResumeRule.resumeFromMs(10_000.0, 2_500.0, TPre.ONE_PASS, emptyList(), 0.0), 0.0)
    }

    @Test
    fun rewindsAtLeastTwoSecondsForShortPasses() {
        assertEquals(8_000.0, ResumeRule.resumeFromMs(10_000.0, 1_300.0, TPre.ONE_PASS, emptyList(), 0.0), 0.0)
    }

    @Test
    fun followsTheTPreSetting() {
        assertEquals(6_000.0, ResumeRule.resumeFromMs(10_000.0, 2_000.0, TPre.TWO_PASSES, emptyList(), 0.0), 0.0)
        assertEquals(7_000.0, ResumeRule.resumeFromMs(10_000.0, 2_000.0, TPre.ONE_AND_HALF_PASSES, emptyList(), 0.0), 0.0)
    }

    @Test
    fun aHoldBeingPressedRewindsToBeforeItsStart() {
        // 長按從 4,000 開始、10,000 暫停：一般倒回到 8,000 看不到長按開頭，要倒回到 4,000 − 2,000
        assertEquals(2_000.0, ResumeRule.resumeFromMs(10_000.0, 2_000.0, TPre.ONE_PASS, listOf(4_000L), 0.0), 0.0)
    }

    @Test
    fun theEarliestActiveNoteWins() {
        assertEquals(1_000.0, ResumeRule.resumeFromMs(10_000.0, 2_000.0, TPre.ONE_PASS, listOf(6_000L, 3_000L), 0.0), 0.0)
    }

    @Test
    fun aNoteStartedJustBeforeThePauseRewindsToTwoSecondsBeforeIt() {
        assertEquals(7_900.0, ResumeRule.resumeFromMs(10_000.0, 2_000.0, TPre.ONE_PASS, listOf(9_900L), 0.0), 0.0)
    }

    @Test
    fun neverGoesBeforeTheSessionStart() {
        assertEquals(-1_000.0, ResumeRule.resumeFromMs(500.0, 2_000.0, TPre.ONE_PASS, emptyList(), -1_000.0), 0.0)
        assertEquals(-1_000.0, ResumeRule.resumeFromMs(5_000.0, 2_000.0, TPre.ONE_PASS, listOf(0L), -1_000.0), 0.0)
    }

    @Test
    fun countdownShowsTheLastThreeBeatsBeforeThePausePoint() {
        val beat = 500.0
        assertEquals(0, ResumeRule.countdownAt(8_400.0, 10_000.0, beat))
        assertEquals(3, ResumeRule.countdownAt(8_500.0, 10_000.0, beat))
        assertEquals(3, ResumeRule.countdownAt(8_999.0, 10_000.0, beat))
        assertEquals(2, ResumeRule.countdownAt(9_000.0, 10_000.0, beat))
        assertEquals(1, ResumeRule.countdownAt(9_999.0, 10_000.0, beat))
        assertEquals(0, ResumeRule.countdownAt(10_000.0, 10_000.0, beat))
    }
}
