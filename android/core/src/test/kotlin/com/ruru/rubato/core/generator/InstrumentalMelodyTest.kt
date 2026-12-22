package com.ruru.rubato.core.generator

import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.generator.Fixtures.assertPlayable
import com.ruru.rubato.core.generator.Fixtures.drums
import com.ruru.rubato.core.generator.Fixtures.grid
import com.ruru.rubato.core.generator.Fixtures.note
import com.ruru.rubato.core.generator.Fixtures.vocal
import com.ruru.rubato.core.geometry.firstFlatSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 沒有人聲但有旋律的段落也產生長按和畫線（WD-13 修訂，2026-12-22）；有人聲照舊，沒有旋律只有打擊樂就是點擊 */
class InstrumentalMelodyTest {
    private val start = 2_000L
    private val end = 30_000L

    /** 一個拉長 1,500 ms 的音（長按）、一串每 250 ms 往上的音（慢，只有器樂規則會畫線）、一串每 125 ms 往上的音（快） */
    private val melody = listOf(
        note(10_000, 1_500, 62),
        note(18_000, 230, 60), note(18_250, 230, 62), note(18_500, 230, 64), note(18_750, 230, 65),
        note(24_125, 115, 60), note(24_250, 115, 62), note(24_375, 115, 64), note(24_500, 115, 65), note(24_625, 115, 67),
    )

    /** 有人聲的段落要整小節都有旋律才會被當成人聲：特別的音以外，每拍補一個一般的音 */
    private val filler = (start until end step 500L)
        .filter { t -> melody.none { t >= it.startMs - 500 && t <= it.endMs } }
        .map { note(it, 300, 60) }

    private fun input(voice: Boolean?, pitch: Boolean = true) = AnalysisInput(
        onsets = drums(0, 40_000),
        beats = grid(),
        pitchNotes = if (!pitch) emptyList() else if (voice == true) melody + filler else melody,
        voiceSegments = if (voice == null) emptyList() else listOf(vocal(0, 40_000, vocal = voice)),
    )

    private fun generate(input: AnalysisInput) = ChartGenerator.generate(input, start, end).also { assertPlayable(it.chart, start, end) }.chart.notes.filter { it.enabled }

    private fun List<Note>.within(from: Long, to: Long) = filter { it.t in from..to }

    @Test
    fun noVoiceButMelodyGetsHoldsAndLines() {
        for (voice in listOf(false, null)) {
            val notes = generate(input(voice = voice))
            val hold = notes.within(10_000, 10_000).filterIsInstance<HoldNote>().single()
            assertEquals(1_500L, hold.durationMs)
            val slow = notes.within(18_000, 18_750).filterIsInstance<LineNote>().single()
            assertEquals(listOf(18_250L, 18_500L, 18_750L), slow.points.map { it.t })
            val fast = notes.within(24_125, 24_625).filterIsInstance<LineNote>().single()
            assertEquals(listOf(24_250L, 24_375L, 24_500L, 24_625L), fast.points.map { it.t })
            for (line in notes.filterIsInstance<LineNote>()) assertEquals(-1, line.firstFlatSegment(ChartGenerator.generate(input(voice), start, end).chart.sweep))
        }
    }

    @Test
    fun drumsStillGiveTheTapsUnderTheMelody() {
        val withMelody = generate(input(voice = false))
        val drumsOnly = generate(input(voice = false, pitch = false))
        val beats = (start..29_500L step 500L).toList()
        // 小節頭、正拍的鼓點照舊：沒被長按、畫線蓋掉的拍都還在
        val taps = withMelody.filterIsInstance<TapNote>().map { it.t }.toSet()
        assertTrue("點擊 ${taps.size} / 打擊樂 ${drumsOnly.size}", taps.size >= beats.size * 0.8)
        assertTrue(withMelody.size > drumsOnly.size - 5)
    }

    @Test
    fun noMelodyMeansOnlyTaps() {
        val notes = generate(input(voice = false, pitch = false))
        assertTrue(notes.all { it is TapNote })
        assertEquals((start..29_500L step 500L).toList(), notes.map { it.t })
        val unvoiced = generate(input(voice = null, pitch = false))
        assertTrue(unvoiced.all { it is TapNote })
    }

    @Test
    fun vocalSectionsKeepTheVocalRules() {
        val notes = generate(input(voice = true))
        // 長按：人聲規則也會產生
        assertEquals(1_500L, notes.within(10_000, 10_000).filterIsInstance<HoldNote>().single().durationMs)
        // 慢的一串（每 250 ms）不是「唱得快」，人聲規則下是點擊，不畫線
        assertTrue(notes.within(18_000, 18_750).none { it is LineNote })
        assertEquals(listOf(18_000L, 18_250L, 18_500L, 18_750L), notes.within(18_000, 18_750).map { it.t })
        // 快的一串照人聲規則畫線
        assertTrue(notes.within(24_125, 24_625).any { it is LineNote })
        // 人聲優先：點擊都是旋律的音，不是鼓點（鼓點在 250 ms 的 hi-hat 半拍也不會被當預設點）
        val starts = (melody + filler).map { it.startMs.toLong() }.toSet()
        assertTrue(notes.filterIsInstance<TapNote>().all { it.t in starts })
    }
}
