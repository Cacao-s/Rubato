package com.ruru.rubato.core.difficulty

import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.TapNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToLong
import kotlin.random.Random

class DifficultyTest {
    private fun tap(t: Long, x: Double = 0.5) = TapNote(t, x, NoteSource.MANUAL)

    /** 每秒 [perSecond] 個點擊，平均分布在 [seconds] 秒裡 */
    private fun steady(perSecond: Int, seconds: Int): List<Note> =
        List(perSecond * seconds) { tap((it * 1000.0 / perSecond).roundToLong()) }

    private fun difficulty(notes: List<Note>, seconds: Int = 60) = Difficulty.of(notes, 0, seconds * 1000L)

    private fun effective(notes: List<Note>, seconds: Int = 60) = Difficulty.effectiveDensity(notes, 0, seconds * 1000L)

    @Test
    fun anchorsFromTheResearch() {
        // tech-analysis〈初版公式〉：每秒 2 個有效點 → 4；5 → 25；7 → 49；10 → 100
        assertEquals(4, difficulty(steady(2, 60)))
        assertEquals(25, difficulty(steady(5, 60)))
        assertEquals(49, difficulty(steady(7, 60)))
        assertEquals(100, difficulty(steady(10, 60)))
    }

    @Test
    fun staysWithinOneToHundred() {
        assertEquals(1, difficulty(emptyList()))
        assertEquals(1, difficulty(listOf(tap(1000))))
        assertEquals(100, difficulty(steady(20, 60)))
    }

    @Test
    fun sameDensityGivesTheSameDifficultyForShortAndLongRanges() {
        assertEquals(difficulty(steady(5, 30), 30), difficulty(steady(5, 120), 120))
        // 最短的 10 秒範圍：開頭不滿 2 秒的幾段密度偏低，佔比比較大，所以低一點點
        val shortest = difficulty(steady(8, 10), 10)
        val longest = difficulty(steady(8, 300), 300)
        assertEquals(64, longest)
        assertTrue("10 s: $shortest, 300 s: $longest", shortest in longest - 3..longest)
    }

    @Test
    fun aShortDenseBurstCountsMoreThanTheAverage() {
        val calm = steady(2, 60)
        val burst = calm + List(80) { tap(30_000L + it * 100L + 50, 0.2) }
        val spread = calm + List(80) { tap(it * 750L + 25, 0.2) }
        assertTrue(effective(burst) > effective(spread))
    }

    @Test
    fun holdsLinesAndSimultaneousPressesWeighMore() {
        val times = List(120) { it * 500L }
        val taps = times.map { tap(it) }
        val holds = times.map { HoldNote(it, 0.5, 400, NoteSource.MANUAL) }
        val lines = times.map { LineNote(it, 0.5, listOf(LinePoint(it + 100, 0.5), LinePoint(it + 200, 0.5)), NoteSource.MANUAL) }
        val pairs = times.flatMap { listOf(tap(it, 0.3), tap(it, 0.7)) }

        assertTrue(effective(holds) > effective(taps))
        assertTrue(effective(lines) > effective(holds))
        // 兩個同時按：每個乘 1.25，總共 2.5 倍
        assertEquals(effective(taps) * 2.5, effective(pairs), 1e-9)
    }

    @Test
    fun aHeldHoldMakesOtherNotesHeavier() {
        val taps = List(40) { tap(10_000L + it * 250L, 0.7) }
        val holdAlone = listOf(HoldNote(9_000, 0.2, 20_000, NoteSource.MANUAL))
        val together = Difficulty.effectiveDensity(holdAlone + taps, 0, 60_000)
        val separate = Difficulty.effectiveDensity(holdAlone, 0, 60_000) + Difficulty.effectiveDensity(taps, 0, 60_000)
        assertTrue(together > separate)
    }

    @Test
    fun addingANoteNeverLowersAndRemovingNeverRaises() {
        val random = Random(20261221)
        repeat(300) {
            val notes = randomChart(random)
            val base = effective(notes)
            val baseDifficulty = difficulty(notes)
            val added = notes + randomNote(random)
            assertTrue(effective(added) >= base - 1e-9)
            assertTrue(difficulty(added) >= baseDifficulty)
            if (notes.isNotEmpty()) {
                val removed = notes.toMutableList().apply { removeAt(random.nextInt(size)) }
                assertTrue(effective(removed) <= base + 1e-9)
                assertTrue(difficulty(removed) <= baseDifficulty)
            }
        }
    }

    @Test
    fun deterministicAndIndependentOfInputOrder() {
        val notes = randomChart(Random(7))
        val first = effective(notes)
        assertEquals(first, effective(notes), 0.0)
        assertEquals(first, effective(notes.shuffled(Random(1))), 1e-9)
        assertEquals(difficulty(notes), difficulty(notes.reversed()))
    }

    @Test
    fun parametersLiveInOnePlace() {
        val linear = DifficultyParams(p = 1.0)
        assertEquals(10, Difficulty.of(steady(10, 60), 0, 60_000, linear))
        assertEquals(50, Difficulty.of(steady(5, 60), 0, 60_000, DifficultyParams(c = 2.0)))
        assertEquals(1, Difficulty.FORMULA_VERSION)
    }

    private fun randomChart(random: Random): List<Note> = List(random.nextInt(0, 200)) { randomNote(random) }

    private fun randomNote(random: Random): Note {
        val t = random.nextLong(0, 60_000)
        val x = random.nextDouble()
        return when (random.nextInt(3)) {
            0 -> tap(t, x)
            1 -> HoldNote(t, x, random.nextLong(50, 4_000), NoteSource.MANUAL)
            else -> LineNote(t, x, List(random.nextInt(1, 6)) { LinePoint(t + 100L * (it + 1), x) }, NoteSource.MANUAL)
        }
    }
}
