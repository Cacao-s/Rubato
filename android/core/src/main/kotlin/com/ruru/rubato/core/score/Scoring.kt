package com.ruru.rubato.core.score

import com.ruru.rubato.core.MAX_SCORE
import com.ruru.rubato.core.Rank
import com.ruru.rubato.core.judge.Grade

/** 分數（F4、data-model〈判定單位、分數、評級、連擊〉）：整數運算，Android、iOS 算出一樣的數字 */
object Scoring {
    /**
     * `⌊1,000,000 × (100 × Perfect ＋ 70 × Great ＋ 30 × Good) ÷ (100 × N)⌋`，N 是判定單位總數。
     * 無條件捨去，只有全部 Perfect 才是 1,000,000；遊玩中代已經判定的次數。
     */
    fun score(perfect: Int, great: Int, good: Int, totalUnits: Int): Long {
        require(totalUnits > 0) { "totalUnits must be > 0: $totalUnits" }
        require(perfect >= 0 && great >= 0 && good >= 0) { "counts must be >= 0" }
        require(perfect.toLong() + great + good <= totalUnits) { "more judged units than totalUnits" }
        val earned = Grade.PERFECT.scorePercent.toLong() * perfect +
            Grade.GREAT.scorePercent.toLong() * great +
            Grade.GOOD.scorePercent.toLong() * good
        return MAX_SCORE * earned / (100L * totalUnits)
    }
}

/** 一局的成績（S7 結算要的） */
data class ScoreSummary(
    val score: Long,
    val rank: Rank,
    val maxCombo: Int,
    val perfect: Int,
    val great: Int,
    val good: Int,
    val miss: Int,
)

/**
 * 遊玩中累計分數與連擊：照判定定下來的順序 [add]。
 * 連擊是連續不是 Miss 的次數，Miss 歸零；最大連擊是這一局的最大值（F4）。
 * 判定作廢（暫停時的長按、畫線）時，用 [of] 從剩下的判定重算。
 */
class ScoreTracker(val totalUnits: Int) {
    init {
        require(totalUnits > 0) { "totalUnits must be > 0: $totalUnits" }
    }

    var perfect = 0
        private set
    var great = 0
        private set
    var good = 0
        private set
    var miss = 0
        private set
    var combo = 0
        private set
    var maxCombo = 0
        private set

    val judgedUnits: Int get() = perfect + great + good + miss

    val score: Long get() = Scoring.score(perfect, great, good, totalUnits)

    val rank: Rank get() = Rank.of(score)

    fun add(grade: Grade) {
        check(judgedUnits < totalUnits) { "more judgments than units" }
        when (grade) {
            Grade.PERFECT -> perfect++
            Grade.GREAT -> great++
            Grade.GOOD -> good++
            Grade.MISS -> miss++
        }
        combo = if (grade == Grade.MISS) 0 else combo + 1
        maxCombo = maxOf(maxCombo, combo)
    }

    fun summary(): ScoreSummary = ScoreSummary(score, rank, maxCombo, perfect, great, good, miss)

    companion object {
        fun of(grades: Iterable<Grade>, totalUnits: Int): ScoreTracker =
            ScoreTracker(totalUnits).also { tracker -> grades.forEach(tracker::add) }
    }
}
