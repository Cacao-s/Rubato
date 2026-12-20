package com.ruru.rubato.core.score

import com.ruru.rubato.core.MAX_SCORE
import com.ruru.rubato.core.Rank
import com.ruru.rubato.core.judge.Grade
import com.ruru.rubato.core.judge.Grade.GOOD
import com.ruru.rubato.core.judge.Grade.GREAT
import com.ruru.rubato.core.judge.Grade.MISS
import com.ruru.rubato.core.judge.Grade.PERFECT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ScoringTest {
    @Test
    fun matchesDataModelExample() {
        // data-model〈推算〉：Perfect 250、Great 30、Good 5、Miss 7，N ＝ 292 → 933,219。
        // 文件寫評級 A，但 933,219 ≥ 920,000，照 F4 門檻是 A+（文件筆誤，已回報 PM）
        val score = Scoring.score(perfect = 250, great = 30, good = 5, totalUnits = 292)
        assertEquals(933_219L, score)
        assertEquals(Rank.A_PLUS, Rank.of(score))
    }

    @Test
    fun gradesAreWorth100And70And30AndZeroPercent() {
        assertEquals(listOf(100, 70, 30, 0), Grade.entries.map { it.scorePercent })
        assertEquals(listOf("perfect", "great", "good", "miss"), Grade.entries.map { it.code })
        assertEquals(1_000_000L, Scoring.score(4, 0, 0, 4))
        assertEquals(700_000L, Scoring.score(0, 4, 0, 4))
        assertEquals(300_000L, Scoring.score(0, 0, 4, 4))
        assertEquals(0L, Scoring.score(0, 0, 0, 4))
        assertEquals(900_000L, Scoring.score(2, 1, 0, 3))
    }

    @Test
    fun roundsDownSoOnlyAllPerfectIsMax() {
        assertEquals(766_666L, Scoring.score(2, 0, 1, 3))
        assertEquals(999_985L, Scoring.score(19_999, 1, 0, 20_000))
        assertEquals(999_950L, Scoring.score(19_999, 0, 0, 20_000))
        assertEquals(MAX_SCORE, Scoring.score(20_000, 0, 0, 20_000))
    }

    @Test
    fun usesLongArithmeticForHugeCharts() {
        assertEquals(MAX_SCORE, Scoring.score(1_000_000, 0, 0, 1_000_000))
        assertEquals(999_999L, Scoring.score(999_999, 1, 0, 1_000_000))
    }

    @Test
    fun scoreDuringPlayUsesJudgedCountsOverTheWholeN() {
        assertEquals(250_000L, Scoring.score(1, 0, 0, 4))
    }

    @Test
    fun rejectsImpossibleCounts() {
        assertThrows(IllegalArgumentException::class.java) { Scoring.score(0, 0, 0, 0) }
        assertThrows(IllegalArgumentException::class.java) { Scoring.score(3, 1, 1, 4) }
        assertThrows(IllegalArgumentException::class.java) { Scoring.score(-1, 0, 0, 4) }
    }

    @Test
    fun comboCountsConsecutiveNonMissesAndResetsOnMiss() {
        val tracker = ScoreTracker(8)
        val combos = listOf(PERFECT, PERFECT, GREAT, MISS, PERFECT, GOOD, MISS, MISS).map {
            tracker.add(it)
            tracker.combo
        }
        assertEquals(listOf(1, 2, 3, 0, 1, 2, 0, 0), combos)
        assertEquals(3, tracker.maxCombo)
        assertEquals(
            ScoreSummary(score = Scoring.score(3, 1, 1, 8), rank = Rank.C, maxCombo = 3, perfect = 3, great = 1, good = 1, miss = 3),
            tracker.summary(),
        )
    }

    @Test
    fun rebuildingFromGradesMatchesAddingOneByOne() {
        val grades = listOf(PERFECT, MISS, GREAT, GREAT, PERFECT)
        val incremental = ScoreTracker(5).also { t -> grades.forEach(t::add) }
        assertEquals(incremental.summary(), ScoreTracker.of(grades, 5).summary())
        assertEquals(incremental.combo, ScoreTracker.of(grades, 5).combo)
    }

    @Test
    fun rankFollowsTheThresholds() {
        fun rankOf(perfect: Int, great: Int, total: Int) =
            ScoreTracker.of(List(perfect) { PERFECT } + List(great) { GREAT } + List(total - perfect - great) { MISS }, total).rank

        assertEquals(Rank.S_PLUS, rankOf(98, 0, 100))
        assertEquals(Rank.S, rankOf(97, 1, 100))
        assertEquals(Rank.C_PLUS, rankOf(7, 0, 10))
        assertEquals(Rank.C, rankOf(6, 1, 10))
    }

    @Test
    fun trackerRefusesMoreJudgmentsThanUnits() {
        val tracker = ScoreTracker(1)
        tracker.add(PERFECT)
        assertThrows(IllegalStateException::class.java) { tracker.add(PERFECT) }
        assertThrows(IllegalArgumentException::class.java) { ScoreTracker(0) }
    }
}
