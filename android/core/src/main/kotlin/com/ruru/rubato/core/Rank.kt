package com.ruru.rubato.core

const val MAX_SCORE = 1_000_000L

/** 評級（F4）：門檻由高到低排，code 是存進資料庫的代碼（D-14） */
enum class Rank(val code: String, val minScore: Long) {
    S_PLUS("s_plus", 980_000),
    S("s", 950_000),
    A_PLUS("a_plus", 920_000),
    A("a", 880_000),
    B_PLUS("b_plus", 840_000),
    B("b", 800_000),
    C_PLUS("c_plus", 700_000),
    C("c", 0);

    companion object {
        fun of(score: Long): Rank {
            require(score in 0..MAX_SCORE) { "score out of range: $score" }
            return entries.first { score >= it.minScore }
        }
    }
}
