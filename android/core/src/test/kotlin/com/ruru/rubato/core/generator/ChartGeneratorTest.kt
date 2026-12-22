package com.ruru.rubato.core.generator

import com.ruru.rubato.core.analysis.BeatGrid
import com.ruru.rubato.core.analysis.OnsetBand
import com.ruru.rubato.core.analysis.pitch.PitchNote
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.difficulty.Difficulty
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.firstFlatSegment
import com.ruru.rubato.core.geometry.passIndex
import com.ruru.rubato.core.generator.Fixtures.BEAT
import com.ruru.rubato.core.generator.Fixtures.assertPlayable
import com.ruru.rubato.core.generator.Fixtures.drums
import com.ruru.rubato.core.generator.Fixtures.grid
import com.ruru.rubato.core.generator.Fixtures.note
import com.ruru.rubato.core.generator.Fixtures.onset
import com.ruru.rubato.core.generator.Fixtures.onsetsFor
import com.ruru.rubato.core.generator.Fixtures.vocal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ChartGeneratorTest {
    private val start = 2_000L
    private val end = 30_000L

    /** 每拍一個 300 ms 的音，音高 60、62、64、62 輪流；[skip] 的時間不放 */
    private fun plainMelody(fromMs: Long = start, untilMs: Long = end, skip: (Long) -> Boolean = { false }): List<PitchNote> =
        (fromMs until untilMs step BEAT).filterNot(skip).mapIndexed { i, t -> note(t, 300, listOf(60, 62, 64, 62)[i % 4]) }

    private fun sung(melody: List<PitchNote>) = AnalysisInput(
        onsets = onsetsFor(melody),
        beats = grid(),
        pitchNotes = melody,
        voiceSegments = listOf(vocal(0, 40_000)),
    )

    private fun generate(input: AnalysisInput): GeneratedChart {
        val result = ChartGenerator.generate(input, start, end)
        assertPlayable(result.chart, start, end)
        return result
    }

    private fun GeneratedChart.enabled(): List<Note> = chart.notes.filter { it.enabled }

    private fun GeneratedChart.at(t: Long): Note = enabled().single { it.t == t }

    @Test
    fun normalSungNotesBecomeTaps() {
        val result = generate(sung(plainMelody()))
        val enabled = result.enabled()
        assertTrue(enabled.all { it is TapNote && it.source == NoteSource.AUTO })
        // 結尾最後一個點距離結束至少 0.5 拍：29,750 之後不放
        assertEquals((start..29_500L step BEAT).toList(), enabled.map { it.t })
    }

    @Test
    fun longOrHighNotesBecomeHolds() {
        val special = setOf(6_000L, 6_500L, 7_000L, 10_000L, 14_000L)
        val melody = plainMelody { it in special } + listOf(
            note(6_000, 1_200, 62), // 拉長：≥ max(1 拍, 400 ms)
            note(10_000, 300, 72), // 高音：前 15%，≥ max(0.5 拍, 250 ms)
            note(14_000, 200, 72), // 高音但太短
        )
        val result = generate(sung(melody))
        assertEquals(1_200L, (result.at(6_000) as HoldNote).durationMs)
        assertEquals(300L, (result.at(10_000) as HoldNote).durationMs)
        assertTrue(result.at(14_000) is TapNote)
        assertTrue(result.at(start) is TapNote)
        assertEquals(2, result.enabled().count { it is HoldNote })
    }

    @Test
    fun fastLegatoSingingBecomesALine() {
        val run = (0 until 6).map { note(16_500L + it * 125, 115, listOf(60, 62, 64, 65, 64, 62)[it]) }
        val result = generate(sung(plainMelody { it in 16_500L..17_000L } + run))
        val line = result.at(16_500) as LineNote
        assertEquals(listOf(16_625L, 16_750L, 16_875L, 17_000L, 17_125L), line.points.map { it.t })
        assertEquals(1, result.enabled().count { it is LineNote })
    }

    @Test
    fun linesAreNeverFlat() {
        // 每 125 ms 一個音、音高每次差 5 個半音：照音高走的話每一段都太平，一定要換成斜度夠的形狀或拆成點擊
        val run = (0 until 6).map { note(16_500L + it * 125, 115, 55 + 5 * (it % 2) + it / 2) }
        val result = generate(sung(plainMelody { it in 16_500L..17_000L } + run))
        val lines = result.enabled().filterIsInstance<LineNote>()
        assertTrue(lines.isNotEmpty())
        for (line in lines) assertEquals(-1, line.firstFlatSegment(result.chart.sweep))
    }

    @Test
    fun fastDetachedSingingBecomesDenseTaps() {
        val times = (0 until 6).map { 20_500L + it * 125 }
        val run = times.map { note(it, 60, 67) }
        val result = generate(sung(plainMelody { it in 20_500L..21_000L } + run))
        for (t in times) assertTrue(result.at(t) is TapNote)
        assertTrue(result.enabled().none { it is LineNote })
    }

    @Test
    fun denseTapsAreCappedAtEightPerSecond() {
        val times = (0 until 8).map { 20_500L + it * 100 }
        val run = times.map { note(it, 40, 67) }
        val result = generate(sung(plainMelody { it in 20_500L..21_500L } + run))
        val taps = result.enabled().filter { it.t in 20_500L..21_200L }.map { it.t }
        assertTrue(taps.zipWithNext().all { (a, b) -> b - a >= 125 })
        // 多出來的進候選池
        assertTrue(result.chart.notes.any { !it.enabled && it.t in times })
    }

    @Test
    fun linesAreSplitAtTheTurningPoint() {
        // 判定線起點 2,000、一趟 2,000 ms：22,000 是轉折點
        val run = (0 until 6).map { note(21_625L + it * 125, 115, 60 + it) }
        val result = generate(sung(plainMelody { it in 21_500L..22_000L } + run))
        val lines = result.enabled().filterIsInstance<LineNote>()
        assertEquals(listOf(21_625L, 22_000L), lines.map { it.t })
        val sweep = result.chart.sweep
        for (line in lines) {
            val pass = sweep.passIndex(line.t.toDouble())
            assertTrue(line.points.all { sweep.passIndex(it.t.toDouble()) == pass })
        }
    }

    @Test
    fun sectionsWithoutVoiceFollowTheDrums() {
        val input = AnalysisInput(
            onsets = drums(0, 40_000),
            beats = grid(),
            pitchNotes = plainMelody(),
            voiceSegments = listOf(vocal(0, 40_000, vocal = false)),
        )
        val result = generate(input)
        val enabled = result.enabled()
        assertTrue(enabled.all { it is TapNote })
        assertEquals((start..29_500L step BEAT).toList(), enabled.map { it.t })
        // hi-hat 的半拍進候選池，重要度排在所有預設的點後面
        val pool = result.chart.notes.filter { !it.enabled }
        assertTrue(pool.isNotEmpty())
        assertTrue(pool.size <= result.chart.density.base)
        assertTrue(pool.all { it.t % BEAT == 250L })
        assertTrue(pool.maxOf { it.importance!! } < enabled.minOf { it.importance!! })
        assertEquals(enabled.size, result.chart.density.base)
    }

    @Test
    fun strongDownbeatsGetAPairAtMostTwoAtOnce() {
        val input = AnalysisInput(onsets = drums(0, 40_000, strongHeads = true), beats = grid())
        val result = generate(input)
        val enabled = result.enabled()
        assertEquals(2, ChartStats.maxSimultaneous(enabled))
        val heads = (start..29_500L step 4 * BEAT).toList()
        for (head in heads) {
            val pair = enabled.filter { it.t == head }
            assertEquals("小節頭 $head", 2, pair.size)
            assertEquals(1.0, pair[0].x + pair[1].x, 1e-9)
        }
        assertTrue(enabled.filter { it.t !in heads }.groupBy { it.t }.values.all { it.size == 1 })
    }

    @Test
    fun whiteNoiseOnsetsAreFilteredByRelativeStrength() {
        // 持續的白噪音：每秒 4 個、強度不到真正打擊的 1/10，而且都不在格線上
        val noiseTimes = (0 until 160).map { 62L + it * 250 }
        val noise = noiseTimes.flatMap { t -> OnsetBand.entries.map { band -> onset(t, band, 0.3f) } }
        val input = AnalysisInput(onsets = drums(0, 40_000) + noise, beats = grid())
        val chart = generate(input).chart
        assertTrue(chart.notes.none { it.t in noiseTimes })
        assertEquals((start..29_500L step BEAT).toList(), chart.notes.filter { it.enabled }.map { it.t })

        // 規則層：篩掉之後候選裡完全沒有假起音；門檻關掉的話會混進來（證明上面不是剛好沒挑到）
        fun candidateTimes(config: GeneratorConfig) =
            ChartRules(config, SongGrid(chart.timing, config.gridSnapMs), chart.sweep).candidates(input, start, end).map { it.t }
        assertTrue(candidateTimes(GeneratorConfig()).none { it in noiseTimes })
        assertTrue(candidateTimes(GeneratorConfig(onsetMinRelativeStrength = 0.0)).any { it in noiseTimes })
    }

    @Test
    fun withoutModelsOnlyOnsetsAndBeatsAreUsed() {
        val result = generate(AnalysisInput(onsets = drums(0, 40_000), beats = grid()))
        val enabled = result.enabled()
        assertTrue(enabled.all { it is TapNote })
        assertEquals((start..29_500L step BEAT).toList(), enabled.map { it.t })
    }

    @Test
    fun withoutVoiceModelTheMelodyDecidesWhereTheVoiceIs() {
        // 旋律在半拍上，鼓在正拍上：有旋律的地方跟旋律，沒有旋律的後半段跟鼓
        val melody = (start until 16_000L step BEAT).mapIndexed { i, t -> note(t + 250, 300, 60 + i % 5) }
        val input = AnalysisInput(onsets = drums(0, 40_000) + onsetsFor(melody), beats = grid(), pitchNotes = melody)
        val enabled = generate(input).enabled()
        assertEquals(melody.map { it.startMs.toLong() }, enabled.filter { it.t < 16_000 }.map { it.t })
        assertTrue(enabled.filter { it.t >= 18_000 }.all { it.t % BEAT == 0L })
        assertTrue(enabled.any { it.t >= 18_000 })
    }

    @Test
    fun noBeatsMeansNoRhythm() {
        val input = AnalysisInput(onsets = emptyList(), beats = BeatGrid.EMPTY)
        assertThrows(NoRhythmException::class.java) { ChartGenerator.generate(input, start, end) }
    }

    @Test
    fun chartCarriesGridSweepDensityAndAnalyzedSpan() {
        val result = generate(sung(plainMelody()))
        val chart = result.chart
        assertEquals(Geometry.VERSION, chart.geometryVersion)
        assertEquals(120.0, chart.timing.bpm, 0.0)
        // 範圍前後各多 4 拍
        assertEquals(start - 4 * BEAT, chart.timing.beats.first())
        assertEquals(29_500L + 4 * BEAT, chart.timing.beats.last())
        assertTrue(chart.timing.bars.all { chart.timing.beats[it] % 2_000 == 0L })
        // 一趟 4 拍、起點是範圍內第一個小節頭
        assertEquals(2_000L, chart.sweep.periodMs)
        assertEquals(2_000L, chart.sweep.originMs)
        assertEquals(1.0, chart.density.value, 0.0)
        assertEquals(ChartGenerator.VERSION, chart.analyzed.single().gen)
        assertEquals(GeneratorConfig.VERSION, chart.analyzed.single().cfg)
        assertEquals(start, chart.analyzed.single().startMs)
        assertEquals(end, chart.analyzed.single().endMs)
        assertTrue(chart.notes.filter { it.source == NoteSource.AUTO }.all { it.importance!! in 0.0..1.0 })
        val playable = chart.playableNotes(start, end)
        assertEquals(Difficulty.of(playable, start, end), result.difficulty)
        // 存成 JSON 再讀回來一模一樣（數值已經照 JSON 的位數取過）
        assertEquals(chart, ChartJson.decode(ChartJson.encode(chart)))
    }

    @Test
    fun randomSongsAlwaysKeepEdgeOverlapAndSimultaneousRules() {
        repeat(12) { seed ->
            val input = randomSong(Random(seed))
            val result = ChartGenerator.generate(input, start, end)
            assertPlayable(result.chart, start, end)
            assertTrue(result.chart.notes.all { NotePlacement(result.chart.sweep).inBounds(it) })
            for (value in listOf(0.5, 0.8, 1.5, 2.0)) {
                assertPlayable(DensityAdjuster.apply(result.chart, value), start, end)
            }
        }
    }

    /** 隨機的歌：主歌（有人聲）和間奏每 8 秒輪流，旋律長短、快慢、高低混在一起 */
    private fun randomSong(random: Random): AnalysisInput {
        val melody = ArrayList<PitchNote>()
        var t = 0L
        while (t < 40_000) {
            val fast = random.nextInt(5) == 0
            if (fast) {
                repeat(4 + random.nextInt(5)) {
                    melody += note(t, 80L + random.nextInt(50), 55 + random.nextInt(12))
                    t += 125
                }
            } else {
                val length = 150L + random.nextInt(1_500)
                melody += note(t, length, 50 + random.nextInt(30), random.nextFloat())
                t += length + random.nextInt(400)
            }
            t = (t / 125) * 125 + random.nextInt(3) * 10L
        }
        val voices = (0 until 5).map { vocal(it * 8_000L, it * 8_000L + 8_000, vocal = it % 2 == 0) }
        return AnalysisInput(
            onsets = drums(0, 40_000, strongHeads = true) + onsetsFor(melody),
            beats = grid(),
            pitchNotes = melody,
            voiceSegments = voices,
        )
    }

    @Test
    fun noModelFallbackIsDeterministic() {
        val input = AnalysisInput(onsets = drums(0, 40_000, strongHeads = true), beats = grid())
        assertEquals(ChartGenerator.generate(input, start, end), ChartGenerator.generate(input, start, end))
        assertFalse(ChartGenerator.generate(input, start, end).chart.notes.isEmpty())
    }
}
