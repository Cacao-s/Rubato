package com.ruru.rubato.core.generator

import com.ruru.rubato.core.analysis.BeatGrid
import com.ruru.rubato.core.analysis.Onset
import com.ruru.rubato.core.analysis.SignalAnalysis
import com.ruru.rubato.core.analysis.pitch.PitchNote
import com.ruru.rubato.core.analysis.voice.VoiceSegment
import com.ruru.rubato.core.chart.AnalyzedSpan
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.ChartValidator
import com.ruru.rubato.core.chart.Density
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.NoteKind
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.Timing
import com.ruru.rubato.core.difficulty.Difficulty
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.JudgeLine
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 一段分析的結果。[onsets]、[beats]、[pitchNotes]、[voiceSegments] 的時間都從分析音訊的第 0 個樣本算起，
 * [audioStartMs] 是那個樣本在歌裡的時間（`DecodedPcm.startUs` ÷ 1000）。分析範圍前後各多留 4 拍（D-41）。
 * 模型沒載入時 [pitchNotes]、[voiceSegments] 給空清單。
 */
data class AnalysisInput(
    val onsets: List<Onset>,
    val beats: BeatGrid,
    val pitchNotes: List<PitchNote> = emptyList(),
    val voiceSegments: List<VoiceSegment> = emptyList(),
    val audioStartMs: Long = 0,
) {
    companion object {
        fun of(
            signal: SignalAnalysis,
            pitchNotes: List<PitchNote> = emptyList(),
            voiceSegments: List<VoiceSegment> = emptyList(),
            audioStartMs: Long = 0,
        ): AnalysisInput = AnalysisInput(signal.onsets.onsets, signal.beats, pitchNotes, voiceSegments, audioStartMs)
    }
}

/** 產生的結果：譜面（已經過 [ChartValidator]）和範圍內的難度（[Difficulty.of]） */
data class GeneratedChart(val chart: Chart, val difficulty: Int)

/** 歌裡的一段時間 [startMs, endMs) */
data class TimeSpan(val startMs: Long, val endMs: Long)

/** 這段抓不到節奏（例如整段安靜、沒有拍點）：design S4 的「換一段」 */
class NoRhythmException(message: String) : Exception(message)

/**
 * 自動產生節奏點（F2、D-44～D-47、D-61）。
 * 1. 節拍格線、判定線（D-47 走整數拍，起點對齊範圍內第一個小節頭）。
 * 2. 規則挑出點和候選（[ChartRules]），算重要度（D-45）。
 * 3. 照時間順序貪婪擺左右位置（D-46），自動產生同時最多 2 個（D-61）；放不下先降級，再不行進候選池。
 * 4. 候選池最多再一倍，標未啟用但也擺好位置（M-16）。
 * 5. [ChartValidator] 檢查、[Difficulty.of] 算難度。
 *
 * 重要度分兩段：預設啟用的點在 0.5～1、候選池在 0～0.499（各自照 D-45 公式排），
 * 所以整首加減（[DensityAdjuster]）拉回 1.0 倍正好是剛產生的那一份。
 */
object ChartGenerator {
    /** 產生器版本，寫進 `analyzed[].gen`；規則改了要改版 */
    const val VERSION = "1.1.0"

    /** 建立遊戲：在 [rangeStartMs, rangeEndMs)（歌曲時間）產生整份譜面 */
    fun generate(
        input: AnalysisInput,
        rangeStartMs: Long,
        rangeEndMs: Long,
        config: GeneratorConfig = GeneratorConfig(),
    ): GeneratedChart {
        require(rangeStartMs >= 0 && rangeEndMs > rangeStartMs) { "range needs 0 <= start < end" }
        val timing = timingFor(input, rangeStartMs, rangeEndMs, config.seamPadBeats)
        val sweep = sweepFor(input.beats.bpm, timing, rangeStartMs)
        val grid = SongGrid(timing, config.gridSnapMs)
        val placer = Placer(NotePlacement(sweep), config.placement)
        val span = generateSpan(input, grid, sweep, placer, rangeStartMs, rangeEndMs, emptyList(), config)
        val chart = Chart(
            geometryVersion = Geometry.VERSION,
            timing = timing,
            sweep = sweep,
            density = Density(1.0, span.base),
            analyzed = listOf(AnalyzedSpan(rangeStartMs, rangeEndMs, VERSION, GeneratorConfig.VERSION)),
            notes = span.notes.sortedWith(NOTE_ORDER),
        )
        val result = finish(chart, rangeStartMs, rangeEndMs)
        check(ChartStats.maxSimultaneous(chart.playableNotes(rangeStartMs, rangeEndMs)) <= ChartStats.MAX_SIMULTANEOUS_AUTO)
        return result
    }

    /** 改範圍時，[rangeStartMs, rangeEndMs) 裡還沒分析過、要先分析再 [extend] 的時段 */
    fun missingSpans(chart: Chart, rangeStartMs: Long, rangeEndMs: Long): List<TimeSpan> {
        val result = ArrayList<TimeSpan>()
        var cursor = rangeStartMs
        for (span in chart.analyzed.sortedBy { it.startMs }) {
            if (span.endMs <= cursor) continue
            if (span.startMs >= rangeEndMs) break
            if (span.startMs > cursor) result += TimeSpan(cursor, span.startMs)
            cursor = max(cursor, span.endMs)
        }
        if (cursor < rangeEndMs) result += TimeSpan(cursor, rangeEndMs)
        return result
    }

    /**
     * 改範圍放寬到沒分析過的地方（WD-31、tech-analysis〈改範圍接縫〉）：只在 [span] 產生新的點。
     * - 原本的點（含玩家改過的）一個都不動；新的點落在舊點 1 拍以內的丟掉，擺放時把舊點當成已經放好的。
     * - 拍子格線接上舊的；判定線不變。
     * - 新段的點照目前的拉桿倍率啟用，`density.base` 加上新段 1.0 倍時的數量，`analyzed` 加一段。
     * [input] 是 [span] 前後各多 4 拍的分析；[rangeStartMs]、[rangeEndMs] 是改完的範圍（算難度、檢查用）。
     */
    fun extend(
        chart: Chart,
        span: TimeSpan,
        input: AnalysisInput,
        rangeStartMs: Long,
        rangeEndMs: Long,
        config: GeneratorConfig = GeneratorConfig(),
    ): GeneratedChart {
        require(span.endMs > span.startMs) { "span needs start < end" }
        require(chart.analyzed.none { it.startMs < span.endMs && span.startMs < it.endMs }) { "span overlaps analyzed spans" }
        val timing = Seam.mergeTiming(chart, span, input, config)
        val grid = SongGrid(timing, config.gridSnapMs)
        val placer = Placer(NotePlacement(chart.sweep), config.placement)
        chart.notes.filter { it.enabled }.forEach { placer.add(it) }
        val generated = generateSpan(input, grid, chart.sweep, placer, span.startMs, span.endMs, chart.notes, config)
        val value = chart.density.value
        val newNotes = if (value == 1.0) {
            generated.notes
        } else {
            DensityAdjuster.select(chart.sweep, grid.index, chart.notes.filter { it.enabled }, generated.notes, generated.base, value, config)
        }
        val extended = chart.copy(
            timing = timing,
            density = Density(value, chart.density.base + generated.base),
            analyzed = mergeSpans(chart.analyzed + AnalyzedSpan(span.startMs, span.endMs, VERSION, GeneratorConfig.VERSION)),
            notes = (chart.notes + newNotes).sortedWith(NOTE_ORDER),
        )
        return finish(extended, rangeStartMs, rangeEndMs)
    }

    private class SpanResult(val notes: List<Note>, val base: Int)

    /**
     * 在 [spanStart, spanEnd) 產生點並擺好位置。[placer] 裡已經有的點（改範圍時的舊點）當成放好的；
     * [existing] 的 1 拍以內不放新點。
     */
    private fun generateSpan(
        input: AnalysisInput,
        grid: SongGrid,
        sweep: Sweep,
        placer: Placer,
        spanStart: Long,
        spanEnd: Long,
        existing: List<Note>,
        config: GeneratorConfig,
    ): SpanResult {
        val rules = ChartRules(config, grid, sweep)
        val candidates = rules.candidates(input, spanStart, spanEnd).filter { candidate ->
            val reach = config.seamExcludeBeats * grid.beatLength(candidate.t)
            existing.none { candidate.t >= it.t - reach && candidate.t <= it.endMs + reach }
        }
        val specs = SpecFactory(rules.pitchToX, config.placement)
        val enabled = ArrayList<Pair<Note, Candidate>>()
        val demoted = ArrayList<Candidate>()

        fun accept(note: Note, candidate: Candidate) {
            placer.add(note, candidate.midis?.lastOrNull())
            enabled += note to candidate
        }

        fun placeTaps(taps: List<Candidate>) {
            val minGap = 1000.0 / config.maxTapsPerSecond
            var last = Long.MIN_VALUE / 2
            for (tap in taps) {
                val note = if (tap.t - last >= minGap) placer.best(specs.of(tap, enabledImportance(tap))) else null
                if (note == null) {
                    demoted += tap
                } else {
                    accept(note, tap)
                    last = tap.t
                }
            }
        }

        fun place(candidate: Candidate) {
            when (candidate.kind) {
                NoteKind.TAP -> placeTaps(listOf(candidate))
                NoteKind.HOLD -> {
                    val note = placer.best(specs.of(candidate, enabledImportance(candidate)))
                    if (note != null) accept(note, candidate) else placeTaps(listOf(candidate.asTap()))
                }
                NoteKind.LINE -> {
                    val notes = listOf(candidate.t) + candidate.pointTimes
                    for (count in notes.size downTo 2) {
                        val shortened = if (count == notes.size) candidate else candidate.truncated(count)
                        val note = placer.best(specs.of(shortened, enabledImportance(candidate))) ?: continue
                        accept(note, shortened)
                        placeTaps(candidate.toTaps().drop(count))
                        return
                    }
                    placeTaps(candidate.toTaps())
                }
            }
        }

        for (group in groupByTime(candidates.filter { it.enabledByRule })) {
            val pair = group.takeIf { g -> g.size == 2 && g.all { it.kind == NoteKind.TAP } && g[0].pairKey >= 0 && g[0].pairKey == g[1].pairKey }
            val placedPair = pair?.let { placer.bestPair(specs.of(it[0], enabledImportance(it[0])), specs.of(it[1], enabledImportance(it[1]))) }
            if (pair != null && placedPair != null) {
                accept(placedPair.first, pair[0])
                accept(placedPair.second, pair[1])
            } else {
                group.sortedByDescending { it.raw }.forEach(::place)
            }
        }

        val base = enabled.size
        val pool = selectPool(candidates.filter { !it.enabledByRule } + demoted, enabled.map { it.first } + existing, base, grid, config)
        // 候選也一個接一個擺進去，彼此不衝突：拉到 2.0 倍時都能用原本的 x，拉回來位置不變（M-16）
        val poolNotes = pool.map { candidate ->
            val spec = specs.of(candidate, poolImportance(candidate))
            val fitted = placer.best(spec)
            fitted?.let { placer.add(it, candidate.midis?.lastOrNull()) }
            (fitted ?: placer.best(spec, requireFit = false) ?: spec.build(0.5)).withEnabled(false)
        }
        return SpanResult(enabled.map { it.first } + poolNotes, base)
    }

    /** 候選池（D-45）：分數高的先挑，和其他點至少隔 1/4 拍，最多是預設點數的 [GeneratorConfig.poolRatio] 倍 */
    private fun selectPool(
        candidates: List<Candidate>,
        taken: List<Note>,
        base: Int,
        grid: SongGrid,
        config: GeneratorConfig,
    ): List<Candidate> {
        val limit = (config.poolRatio * base).roundToInt()
        val chosen = ArrayList<Candidate>()
        val ordered = candidates.map { if (it.kind == NoteKind.TAP) it else it.asTap() }
            .sortedWith(compareByDescending<Candidate> { it.raw }.thenBy { it.t })
        for (candidate in ordered) {
            if (chosen.size >= limit) break
            val gap = config.poolMinGapBeats * grid.beatLength(candidate.t)
            if (taken.any { candidate.t > it.t - gap && candidate.t < it.endMs + gap }) continue
            if (chosen.any { kotlin.math.abs(it.t - candidate.t) < gap }) continue
            chosen += candidate
        }
        return chosen.sortedBy { it.t }
    }

    /** 譜面寫完的檢查與難度；範圍內一個啟用的點都沒有就是抓不到節奏 */
    private fun finish(chart: Chart, rangeStartMs: Long, rangeEndMs: Long): GeneratedChart {
        ChartValidator.requireValid(chart)
        val playable = chart.playableNotes(rangeStartMs, rangeEndMs)
        if (playable.isEmpty()) throw NoRhythmException("no note in range $rangeStartMs..$rangeEndMs")
        val problems = ChartValidator.rangeProblems(chart, rangeStartMs, rangeEndMs)
        check(problems.isEmpty()) { problems.joinToString("; ") }
        return GeneratedChart(chart, Difficulty.of(playable, rangeStartMs, rangeEndMs))
    }

    /** 範圍內的拍點，前後各多帶 [pad] 拍（data-model `timing.beats`）；拍點不夠就抓不到節奏 */
    private fun timingFor(input: AnalysisInput, fromMs: Long, toMs: Long, pad: Int): Timing {
        val (times, barTimes) = songBeats(input)
        if (times.size < 2 || !(input.beats.bpm > 0)) throw NoRhythmException("no beat")
        val first = times.indexOfFirst { it >= fromMs }
        val last = times.indexOfLast { it < toMs }
        if (first < 0 || last < first) throw NoRhythmException("no beat in range $fromMs..$toMs")
        val from = max(0, first - pad)
        val to = min(times.size - 1, last + pad)
        if (to - from < 1) throw NoRhythmException("only one beat in range $fromMs..$toMs")
        val beats = times.subList(from, to + 1)
        val bars = beats.indices.filter { beats[it] in barTimes }.ifEmpty { (beats.indices step 4).toList() }
        return Timing(max(round1(input.beats.bpm), 0.1), input.beats.variable, beats, bars)
    }

    /** D-47：一趟走 2、4、8 拍裡最接近目標秒數的；起點對齊範圍內第一個小節頭 */
    private fun sweepFor(bpm: Double, timing: Timing, rangeStartMs: Long): Sweep {
        val origin = timing.bars.map { timing.beats[it] }.firstOrNull { it >= rangeStartMs }
            ?: timing.beats.firstOrNull { it >= rangeStartMs }
            ?: rangeStartMs
        return JudgeLine.sweepFor(bpm, JudgeLine.chooseBeatsPerPass(bpm), origin)
    }

    /** 同一時間（30 ms 內，從第一個算起）的候選一組，照時間排 */
    private fun groupByTime(candidates: List<Candidate>): List<List<Candidate>> {
        val sorted = candidates.sortedWith(compareBy<Candidate> { it.t }.thenByDescending { it.raw })
        val groups = ArrayList<MutableList<Candidate>>()
        for (candidate in sorted) {
            val current = groups.lastOrNull()
            if (current != null && candidate.t - current.first().t <= ChartStats.SIMULTANEOUS_WINDOW_MS) current += candidate else groups += mutableListOf(candidate)
        }
        return groups
    }

    private fun mergeSpans(spans: List<AnalyzedSpan>): List<AnalyzedSpan> {
        val result = ArrayList<AnalyzedSpan>()
        for (span in spans.sortedBy { it.startMs }) {
            val last = result.lastOrNull()
            if (last != null && last.endMs == span.startMs && last.gen == span.gen && last.cfg == span.cfg) {
                result[result.size - 1] = last.copy(endMs = span.endMs)
            } else {
                result += span
            }
        }
        return result
    }

    private fun enabledImportance(candidate: Candidate): Double = round3(0.5 + 0.5 * candidate.raw.coerceIn(0.0, 1.0))

    private fun poolImportance(candidate: Candidate): Double = round3(0.499 * candidate.raw.coerceIn(0.0, 1.0))
}

/** 分析的拍點換成歌曲時間（整數毫秒，嚴格遞增）和小節頭的時間 */
internal fun songBeats(input: AnalysisInput): Pair<List<Long>, Set<Long>> {
    val raw = input.beats.beatTimesSec.map { input.audioStartMs + (it * 1000.0).roundToLong() }
    val bars = input.beats.downbeatIndices.filter { it in raw.indices }.map { raw[it] }.toSet()
    val times = ArrayList<Long>(raw.size)
    for (t in raw) if (times.isEmpty() || t > times.last()) times += t
    return times to bars
}

/** 候選 → 擺放用的 [NoteSpec]：音高換成目標 x，畫線每種斜率各一個形狀 */
internal class SpecFactory(private val pitchToX: ((Int) -> Double)?, private val config: PlacementConfig) {
    fun of(candidate: Candidate, importance: Double): NoteSpec {
        val midis = candidate.midis
        val targets = if (midis != null && pitchToX != null) DoubleArray(midis.size) { pitchToX.invoke(midis[it]) } else null
        val shapes = if (candidate.kind == NoteKind.LINE) {
            val head = midis?.first() ?: 0
            config.lineSlopes.map { slope ->
                DoubleArray(candidate.pointTimes.size) { i -> slope * ((midis?.getOrNull(i + 1) ?: head) - head) }
            }
        } else {
            emptyList()
        }
        return NoteSpec(
            t = candidate.t,
            kind = candidate.kind,
            importance = importance,
            durationMs = candidate.durationMs,
            pointTimes = candidate.pointTimes,
            lineShapes = shapes,
            targetX = targets,
            pitch = midis?.firstOrNull(),
            lastPitch = midis?.lastOrNull(),
        )
    }
}

/** 畫線只留前 [count] 個音（count ≥ 2） */
internal fun Candidate.truncated(count: Int): Candidate = Candidate(
    t = t,
    kind = kind,
    role = role,
    strength = strength,
    enabledByRule = enabledByRule,
    pointTimes = pointTimes.take(count - 1),
    midis = midis?.take(count),
).also { it.raw = raw }
