package com.ruru.rubato.core.generator

import com.ruru.rubato.core.analysis.BeatGrid
import com.ruru.rubato.core.analysis.Onset
import com.ruru.rubato.core.analysis.OnsetBand
import com.ruru.rubato.core.analysis.pitch.PitchNote
import com.ruru.rubato.core.analysis.voice.VoiceSegment
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.ChartValidator
import com.ruru.rubato.core.chart.Note
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.math.roundToInt

/** 合成的分析結果：拍子、起音、音符、人聲段落都用毫秒寫，時間從歌的 0 開始 */
internal object Fixtures {
    const val BEAT = 500L

    /** 等速的拍子，每 4 拍一個小節頭（從第 [barPhase] 拍開始） */
    fun grid(bpm: Double = 120.0, fromMs: Long = 0, untilMs: Long = 40_000, shiftMs: Long = 0, barPhase: Int = 0): BeatGrid {
        val beat = 60_000.0 / bpm
        val times = generateSequence(fromMs.toDouble() + shiftMs) { it + beat }.takeWhile { it < untilMs }.map { it / 1000.0 }.toList()
        return BeatGrid(
            bpm = bpm,
            tempoEstimate = bpm,
            variable = false,
            beatFrames = IntArray(times.size) { (times[it] * 200).roundToInt() },
            beatTimesSec = times.toDoubleArray(),
            downbeatIndices = (barPhase until times.size step 4).toList().toIntArray(),
        )
    }

    fun onset(ms: Long, band: OnsetBand = OnsetBand.FULL, strength: Float = 5f) = Onset((ms / 5).toInt(), ms / 1000.0, strength, band)

    fun note(startMs: Long, lengthMs: Long, midi: Int, amplitude: Float = 0.5f) = PitchNote(startMs.toInt(), (startMs + lengthMs).toInt(), midi, amplitude)

    fun vocal(startMs: Long, endMs: Long, vocal: Boolean = true) = VoiceSegment(startMs.toInt(), endMs.toInt(), vocal, 0.9f)

    /** 旋律音的開頭都有全頻帶起音 */
    fun onsetsFor(notes: List<PitchNote>): List<Onset> = notes.map { onset(it.startMs.toLong()) }

    /** 鼓：每拍大鼓（小節頭特別強時 [strongHeads]）、第 2、4 拍小鼓、每半拍 hi-hat */
    fun drums(fromMs: Long, untilMs: Long, strongHeads: Boolean = false): List<Onset> {
        val result = ArrayList<Onset>()
        var t = fromMs
        var beat = 0
        while (t < untilMs) {
            val head = beat % 4 == 0
            result += onset(t, OnsetBand.LOW, if (head && strongHeads) 9f else 5f)
            if (beat % 2 == 1) result += onset(t, OnsetBand.MID, 5f)
            result += onset(t, OnsetBand.HIGH, 3f)
            result += onset(t + BEAT / 2, OnsetBand.HIGH, 3f)
            result += onset(t, OnsetBand.FULL, 6f)
            t += BEAT
            beat++
        }
        return result
    }

    /** 規則產生的譜面一定要守的：格式、範圍、同時最多 2 個、邊緣與遮擋 */
    fun assertPlayable(chart: Chart, rangeStartMs: Long, rangeEndMs: Long, maxSimultaneous: Int = ChartStats.MAX_SIMULTANEOUS_AUTO) {
        assertEquals(emptyList<String>(), ChartValidator.problems(chart))
        assertEquals(emptyList<String>(), ChartValidator.rangeProblems(chart, rangeStartMs, rangeEndMs))
        val enabled = chart.notes.filter { it.enabled }
        assertTrue("同時 ${ChartStats.maxSimultaneous(enabled)} 個", ChartStats.maxSimultaneous(enabled) <= maxSimultaneous)
        assertNoConflicts(chart, enabled, maxSimultaneous)
    }

    fun assertNoConflicts(chart: Chart, enabled: List<Note>, maxSimultaneous: Int) {
        val placement = NotePlacement(chart.sweep)
        for (note in enabled) {
            val check = placement.check(note, enabled.filter { it !== note }, maxSimultaneous)
            assertTrue("$note: ${check.problem} ${check.blockers}", check.ok)
        }
    }
}
