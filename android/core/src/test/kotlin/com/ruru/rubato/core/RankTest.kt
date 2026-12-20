package com.ruru.rubato.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RankTest {
    @Test
    fun thresholdsMatchF4() {
        val cases = listOf(
            1_000_000L to Rank.S_PLUS,
            980_000L to Rank.S_PLUS,
            979_999L to Rank.S,
            950_000L to Rank.S,
            949_999L to Rank.A_PLUS,
            920_000L to Rank.A_PLUS,
            919_999L to Rank.A,
            880_000L to Rank.A,
            879_999L to Rank.B_PLUS,
            840_000L to Rank.B_PLUS,
            839_999L to Rank.B,
            800_000L to Rank.B,
            799_999L to Rank.C_PLUS,
            700_000L to Rank.C_PLUS,
            699_999L to Rank.C,
            0L to Rank.C,
        )
        for ((score, rank) in cases) {
            assertEquals("score $score", rank, Rank.of(score))
        }
    }

    @Test
    fun codesMatchDatabaseCheck() {
        assertEquals(
            listOf("s_plus", "s", "a_plus", "a", "b_plus", "b", "c_plus", "c"),
            Rank.entries.map { it.code },
        )
    }

    @Test
    fun rejectsScoreOutOfRange() {
        assertThrows(IllegalArgumentException::class.java) { Rank.of(-1) }
        assertThrows(IllegalArgumentException::class.java) { Rank.of(MAX_SCORE + 1) }
    }
}
