package com.ruru.rubato.core.generator

import com.ruru.rubato.core.analysis.OnsetBand
import com.ruru.rubato.core.chart.NoteKind
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.Timing
import com.ruru.rubato.core.geometry.passIndex
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** D-45 的「角色」分數：主旋律、大鼓或小鼓、其他起音、hi-hat */
internal enum class Role(val score: Double) {
    MELODY(1.0),
    DRUM(0.8),
    OTHER(0.4),
    HIHAT(0.3),
}

/**
 * 規則挑出來的一個點，還沒擺位置。[strength] 是這首歌裡的百分位（0～1）；[midis] 是線頭＋每個點的音高，主旋律才有。
 * [enabledByRule] 是 false 的進候選池（D-45）。同一組強拍雙押的兩個點 [pairKey] 相同。
 */
internal class Candidate(
    val t: Long,
    val kind: NoteKind,
    val role: Role,
    val strength: Double,
    val enabledByRule: Boolean,
    val durationMs: Long = 0,
    val pointTimes: List<Long> = emptyList(),
    val midis: List<Int>? = null,
    val pairKey: Int = -1,
) {
    /** D-45 公式算出來的分數（0～1），寫進譜面前再分成「預設啟用」「候選池」兩段 */
    var raw: Double = 0.0

    val endMs: Long
        get() = when (kind) {
            NoteKind.HOLD -> t + durationMs
            NoteKind.LINE -> pointTimes.last()
            NoteKind.TAP -> t
        }

    /** 換成點擊（長按降級、畫線拆成密集點擊時用），重要度沿用 */
    fun asTap(at: Long = t, midi: Int? = midis?.firstOrNull(), enabled: Boolean = enabledByRule): Candidate =
        Candidate(at, NoteKind.TAP, role, strength, enabled, midis = midi?.let { listOf(it) }).also { it.raw = raw }

    /** 畫線的每個音各自一個點擊 */
    fun toTaps(): List<Candidate> {
        val times = listOf(t) + pointTimes
        return times.mapIndexed { i, time -> asTap(time, midis?.getOrNull(i)) }
    }
}

/** 節拍格線加上小節頭，給規則和重要度用 */
internal class SongGrid(val timing: Timing, private val gridSnapMs: Long) {
    val index = BeatIndex(timing.beats.toLongArray())
    val barTimes: Set<Long> = timing.bars.map { timing.beats[it] }.toSet()

    fun beatLength(t: Long): Double = index.beatLengthAt(t.toDouble())

    /** 離 1/4 拍格線 [gridSnapMs] 以內就吸過去 */
    fun snapIfNear(t: Long): Long {
        val snapped = index.snap(t, 4)
        return if (abs(snapped - t) <= gridSnapMs) snapped else t
    }

    fun isOnGrid(t: Long): Boolean = index.distanceToGrid(t, 4) <= gridSnapMs

    /** D-45 拍位：小節頭 1.0、正拍 0.75、半拍 0.5、1/4 拍或三連音 0.3、不在格線上 0.15 */
    fun beatScore(t: Long): Double {
        val position = index.position(t.toDouble())
        fun near(p: Double) = abs(index.timeAt(p) - t) <= gridSnapMs
        val beat = Math.round(position).toDouble()
        return when {
            near(beat) -> if (index.timeAt(beat).roundToLong() in barTimes) 1.0 else 0.75
            near(Math.round(position * 2) / 2.0) -> 0.5
            near(Math.round(position * 4) / 4.0) || near(Math.round(position * 3) / 3.0) -> 0.3
            else -> 0.15
        }
    }
}

/**
 * F2 的四條規則（D-44）：
 * - 有人聲的小節：主旋律的音 → 點擊；拉長或高音 → 長按；唱得快 → 畫線（連著唱）或密集點擊（分開唱）。
 * - 沒有人聲的小節：低頻、中頻起音落在正拍、半拍 → 點擊，小節頭一定有（WD-13）；有旋律的話，持續夠久的音 → 長按、快速連續同方向的音 → 畫線。
 * - 其他起音（hi-hat、1/4 拍、不在格線上、有人聲段落裡的伴奏）進候選池（D-45）。
 * - 白噪音的假起音照相對強度先篩掉（D-40）。
 * 沒有 [AnalysisInput.pitchNotes] 時整段都照起音和節拍；沒有 [AnalysisInput.voiceSegments] 時改看主旋律有沒有。
 */
internal class ChartRules(
    private val config: GeneratorConfig,
    private val grid: SongGrid,
    private val sweep: Sweep,
) {
    private class Tone(var start: Long, var end: Long, val midi: Int, val amplitude: Float)

    /** [strength] 是同頻段裡的百分位；[weakerShare] 是同頻段裡比它弱的起音佔多少 */
    private class SongOnset(val t: Long, val band: OnsetBand, val strength: Double, val weakerShare: Double)

    /** 主旋律音高 → 「跟著音高走」的目標 x；這首歌沒有旋律時是 null */
    var pitchToX: ((Int) -> Double)? = null
        private set

    /** 在 [spanStart, spanEnd) 產生候選，含 D-45 的分數 */
    fun candidates(input: AnalysisInput, spanStart: Long, spanEnd: Long): List<Candidate> {
        val latest = spanEnd - (config.endMarginBeats * grid.beatLength(spanEnd)).roundToLong()
        val onsets = songOnsets(input)
        val melody = melody(input, onsets.filter { it.band == OnsetBand.FULL }.map { it.t }.toLongArray())
        pitchToX = pitchMapping(melody)
        val vocal = sections(input, melody)
        val out = ArrayList<Candidate>()
        val inSpan = melody.filter { it.start in spanStart..latest }
        vocalCandidates(inSpan.filter { vocal.isVocal(it.start) }, latest, out)
        instrumentalCandidates(inSpan.filter { !vocal.isVocal(it.start) }, latest, out)
        onsetCandidates(onsets, vocal, spanStart, latest, out)
        score(out)
        return out
    }

    /** D-40：同一頻段強度不到參考值的一定比例就丟掉；留下的記這首歌裡的百分位 */
    private fun songOnsets(input: AnalysisInput): List<SongOnset> {
        val result = ArrayList<SongOnset>()
        for (band in OnsetBand.entries) {
            val inBand = input.onsets.filter { it.band == band }
            if (inBand.isEmpty()) continue
            val sorted = inBand.map { it.strength.toDouble() }.sorted()
            val reference = sorted[((sorted.size - 1) * config.onsetReferencePercentile).toInt()]
            val kept = inBand.filter { it.strength >= reference * config.onsetMinRelativeStrength }
            val keptSorted = kept.map { it.strength.toDouble() }.sorted()
            for (onset in kept) {
                val strength = onset.strength.toDouble()
                result += SongOnset(input.audioStartMs + onset.timeMs, band, rank(keptSorted, strength), weakerShare(keptSorted, strength))
            }
        }
        return result.sortedWith(compareBy({ it.t }, { it.band.ordinal }))
    }

    /**
     * 主旋律：人聲音域內，每個時間點最高的音（更高的音開始時，原本的音在那裡截斷）。
     * 再做時間修正：開頭往 ±35 ms 內最近的起音靠，離 1/4 拍格線 30 ms 內就吸過去（tech-analysis〈流程〉3）。
     */
    private fun melody(input: AnalysisInput, fullOnsets: LongArray): List<Tone> {
        val sorted = input.pitchNotes
            .filter { it.midi in config.melodyMinMidi..config.melodyMaxMidi && it.endMs > it.startMs }
            .map { Tone(input.audioStartMs + it.startMs, input.audioStartMs + it.endMs, it.midi, it.amplitude) }
            .sortedWith(compareBy<Tone>({ it.start }, { -it.midi }, { it.end }))
        val line = ArrayList<Tone>()
        for (tone in sorted) {
            val last = line.lastOrNull()
            if (last == null || tone.start >= last.end) {
                line += tone
            } else if (tone.midi > last.midi) {
                last.end = tone.start
                if (last.end - last.start < config.melodyMinNoteMs) line.removeAt(line.size - 1)
                line += tone
            }
        }
        val corrected = ArrayList<Tone>()
        for (tone in line) {
            val start = grid.snapIfNear(nearest(fullOnsets, tone.start, config.onsetAlignMs) ?: tone.start)
            val end = grid.snapIfNear(tone.end)
            if (end - start < config.melodyMinNoteMs) continue
            val previous = corrected.lastOrNull()
            if (previous != null) {
                if (start <= previous.start) continue
                if (previous.end > start) previous.end = start
            }
            corrected += Tone(start, end, tone.midi, tone.amplitude)
        }
        return corrected
    }

    /** 音域的第 10～90 百分位對到 x 的 [PlacementConfig.pitchMinX]～[PlacementConfig.pitchMaxX] */
    private fun pitchMapping(melody: List<Tone>): ((Int) -> Double)? {
        if (melody.isEmpty()) return null
        val midis = melody.map { it.midi }.sorted()
        val low = midis[((midis.size - 1) * 0.1).toInt()]
        val high = midis[((midis.size - 1) * 0.9).toInt()]
        val p = config.placement
        return { midi ->
            if (high == low) {
                0.5
            } else {
                p.pitchMinX + (p.pitchMaxX - p.pitchMinX) * ((midi - low).toDouble() / (high - low)).coerceIn(0.0, 1.0)
            }
        }
    }

    /** 一小節一個標記：有人聲或沒有；至少連續 [GeneratorConfig.minSectionBars] 小節才換段 */
    private fun sections(input: AnalysisInput, melody: List<Tone>): Sections {
        val beats = grid.timing.beats
        val bounds = ArrayList<Long>()
        val heads = grid.timing.bars.map { beats[it] }
        if (heads.isEmpty() || heads.first() > beats.first()) bounds += beats.first()
        bounds += heads
        val end = beats.last() + (beats.last() - beats[beats.size - 2])
        val voices = input.voiceSegments.filter { it.vocal }.map { (input.audioStartMs + it.startMs) to (input.audioStartMs + it.endMs) }
        val tones = melody.map { it.start to it.end }
        val labels = BooleanArray(bounds.size) { i ->
            val s = bounds[i]
            val e = if (i + 1 < bounds.size) bounds[i + 1] else end
            val length = (e - s).toDouble()
            val melodyCover = overlap(tones, s, e)
            when {
                melody.isEmpty() -> false
                input.voiceSegments.isNotEmpty() -> overlap(voices, s, e) >= config.vocalBarRatio * length && melodyCover > 0
                else -> melodyCover >= config.melodyCoverageForVocal * length
            }
        }
        smooth(labels, config.minSectionBars)
        return Sections(bounds.toLongArray(), labels)
    }

    private fun vocalCandidates(tones: List<Tone>, latest: Long, out: MutableList<Candidate>) {
        if (tones.isEmpty()) return
        val midis = tones.map { it.midi }.sorted()
        val amplitudes = tones.map { it.amplitude.toDouble() }.sorted()
        var i = 0
        while (i < tones.size) {
            var j = i + 1
            while (j < tones.size && tones[j].start - tones[j - 1].start <= fastLimit(tones[j - 1].start)) j++
            val run = tones.subList(i, j)
            if (run.size >= config.fastMinNotes) {
                fastRun(run, amplitudes, out)
            } else {
                for (tone in run) out += single(tone, midis, amplitudes, latest)
            }
            i = j
        }
    }

    private fun fastLimit(t: Long): Double = max(config.fastIntervalBeats * grid.beatLength(t), config.fastIntervalMs.toDouble())

    /**
     * 沒有人聲但有旋律的段落（WD-13 修訂，使用者 2026-12-22）：旋律音也產生長按和畫線，點擊還是跟著鼓。
     * - 長按：持續夠久的旋律音。
     * - 畫線：快速、連續、音高一路往上或往下的一串音（≥ [GeneratorConfig.instrumentalMinLineNotes] 個），畫線不跨轉折點。
     * 其他旋律音不產生點，節奏由 [onsetCandidates] 的鼓點負責。
     */
    private fun instrumentalCandidates(tones: List<Tone>, latest: Long, out: MutableList<Candidate>) {
        if (tones.isEmpty()) return
        val amplitudes = tones.map { it.amplitude.toDouble() }.sorted()
        val rest = ArrayList<Tone>()
        for (tone in tones) {
            val duration = min(tone.end, latest) - tone.start
            val beat = grid.beatLength(tone.start)
            if (duration >= max(config.instrumentalHoldMinBeats * beat, config.instrumentalHoldMinMs.toDouble())) {
                out += Candidate(tone.start, NoteKind.HOLD, Role.MELODY, rank(amplitudes, tone.amplitude.toDouble()), true, durationMs = duration, midis = listOf(tone.midi))
            } else {
                rest += tone
            }
        }
        var i = 0
        while (i < rest.size) {
            var j = i + 1
            var direction = 0
            while (j < rest.size) {
                val previous = rest[j - 1]
                val next = rest[j]
                val step = next.midi - previous.midi
                val interval = max(config.instrumentalRunIntervalBeats * grid.beatLength(previous.start), config.instrumentalRunIntervalMs.toDouble())
                val fits = next.start - previous.start <= interval &&
                    next.start - previous.end <= config.instrumentalLegatoGapMs &&
                    step != 0 && abs(step) <= config.instrumentalMaxStep &&
                    (direction == 0 || (step > 0) == (direction > 0))
                if (!fits) break
                direction = step
                j++
            }
            val run = rest.subList(i, j)
            if (run.size >= config.instrumentalMinLineNotes) {
                for (sub in run.groupBy { sweep.passIndex(it.start.toDouble()) }.values) {
                    if (sub.size < config.instrumentalMinLineNotes) continue
                    out += Candidate(
                        t = sub.first().start,
                        kind = NoteKind.LINE,
                        role = Role.MELODY,
                        strength = rank(amplitudes, sub.first().amplitude.toDouble()),
                        enabledByRule = true,
                        pointTimes = sub.drop(1).map { it.start },
                        midis = sub.map { it.midi },
                    )
                }
            }
            i = j
        }
    }

    /** 一般的音 → 點擊；拉長的音、高音 → 長按（D-44 門檻初值） */
    private fun single(tone: Tone, midis: List<Int>, amplitudes: List<Double>, latest: Long): Candidate {
        val strength = rank(amplitudes, tone.amplitude.toDouble())
        val duration = min(tone.end, latest) - tone.start
        val beat = grid.beatLength(tone.start)
        val long = duration >= max(config.longNoteMinBeats * beat, config.longNoteMinMs.toDouble())
        val high = fractionBelow(midis, tone.midi) >= config.highNotePercentile &&
            duration >= max(config.highNoteMinBeats * beat, config.highNoteMinMs.toDouble())
        return if (long || high) {
            Candidate(tone.start, NoteKind.HOLD, Role.MELODY, strength, true, durationMs = duration, midis = listOf(tone.midi))
        } else {
            Candidate(tone.start, NoteKind.TAP, Role.MELODY, strength, true, midis = listOf(tone.midi))
        }
    }

    /**
     * 唱得快的一段：連著唱的（≥ 3 個音）畫線，畫線不跨判定線的轉折點，跨過就切開；
     * 其他是密集點擊，每秒最多 8 個，多的進候選池。
     */
    private fun fastRun(run: List<Tone>, amplitudes: List<Double>, out: MutableList<Candidate>) {
        val minGap = 1000.0 / config.maxTapsPerSecond
        var lastPress = Long.MIN_VALUE / 2
        fun tap(tone: Tone) {
            val keep = tone.start - lastPress >= minGap
            if (keep) lastPress = tone.start
            out += Candidate(tone.start, NoteKind.TAP, Role.MELODY, rank(amplitudes, tone.amplitude.toDouble()), keep, midis = listOf(tone.midi))
        }
        for (piece in legatoPieces(run)) {
            if (piece.size < config.minLineNotes) {
                piece.forEach(::tap)
                continue
            }
            for (sub in piece.groupBy { sweep.passIndex(it.start.toDouble()) }.values) {
                if (sub.size < 2) {
                    sub.forEach(::tap)
                    continue
                }
                out += Candidate(
                    t = sub.first().start,
                    kind = NoteKind.LINE,
                    role = Role.MELODY,
                    strength = rank(amplitudes, sub.first().amplitude.toDouble()),
                    enabledByRule = true,
                    pointTimes = sub.drop(1).map { it.start },
                    midis = sub.map { it.midi },
                )
                lastPress = sub.last().start
            }
        }
    }

    /** 連著唱：前後音的間隙 ≤ 40 ms、音高差 ≤ 5 個半音的連成一段 */
    private fun legatoPieces(run: List<Tone>): List<List<Tone>> {
        val pieces = ArrayList<MutableList<Tone>>()
        for (tone in run) {
            val current = pieces.lastOrNull()
            val previous = current?.last()
            if (previous != null && tone.start - previous.end <= config.legatoGapMs && abs(tone.midi - previous.midi) <= config.legatoMaxStep) {
                current += tone
            } else {
                pieces += mutableListOf(tone)
            }
        }
        return pieces
    }

    /**
     * 起音：先吸到 1/4 拍格線（30 ms 內），同一個時間的各頻段併成一個。
     * 沒有人聲的小節：低頻或中頻、在正拍或半拍 → 點擊；小節頭沒有起音也放一個；小節頭的低頻很強就左右各一個。
     * 其他（hi-hat、1/4 拍、不在格線上、有人聲小節裡的伴奏）進候選池。
     */
    private fun onsetCandidates(onsets: List<SongOnset>, sections: Sections, spanStart: Long, latest: Long, out: MutableList<Candidate>) {
        class Slot(val t: Long) {
            val onGrid = grid.isOnGrid(t)
            val strength = DoubleArray(OnsetBand.entries.size) { -1.0 }
            var lowWeakerShare = 0.0
        }
        val slots = TreeMap<Long, Slot>()
        for (onset in onsets) {
            val snapped = grid.snapIfNear(onset.t)
            if (snapped < spanStart || snapped > latest) continue
            val slot = slots.getOrPut(snapped) { Slot(snapped) }
            slot.strength[onset.band.ordinal] = max(slot.strength[onset.band.ordinal], onset.strength)
            if (onset.band == OnsetBand.LOW) slot.lowWeakerShare = max(slot.lowWeakerShare, onset.weakerShare)
        }
        for (head in grid.barTimes) {
            if (head in spanStart..latest && !sections.isVocal(head)) slots.getOrPut(head) { Slot(head) }
        }
        val minGap = 1000.0 / config.maxTapsPerSecond
        var lastEnabled = Long.MIN_VALUE / 2
        var pairKey = 0
        for (slot in slots.values) {
            val drum = max(slot.strength[OnsetBand.LOW.ordinal], slot.strength[OnsetBand.MID.ordinal])
            val high = slot.strength[OnsetBand.HIGH.ordinal]
            val full = slot.strength[OnsetBand.FULL.ordinal]
            if (sections.isVocal(slot.t)) {
                out += when {
                    drum >= 0 -> Candidate(slot.t, NoteKind.TAP, Role.DRUM, drum, false)
                    high >= 0 -> Candidate(slot.t, NoteKind.TAP, Role.HIHAT, high, false)
                    else -> Candidate(slot.t, NoteKind.TAP, Role.OTHER, max(full, 0.0), false)
                }
                continue
            }
            val isHead = slot.t in grid.barTimes
            val beatScore = grid.beatScore(slot.t)
            val candidate = when {
                drum >= 0 -> {
                    val onBeat = slot.onGrid && beatScore >= 0.5 && slot.t - lastEnabled >= minGap
                    Candidate(slot.t, NoteKind.TAP, Role.DRUM, drum, onBeat || isHead)
                }
                isHead -> Candidate(slot.t, NoteKind.TAP, Role.OTHER, max(full, 0.0), true)
                high >= 0 -> Candidate(slot.t, NoteKind.TAP, Role.HIHAT, high, false)
                else -> Candidate(slot.t, NoteKind.TAP, Role.OTHER, full, false)
            }
            if (candidate.enabledByRule) lastEnabled = slot.t
            if (isHead && candidate.enabledByRule && slot.lowWeakerShare >= config.pairStrongerThan) {
                val key = pairKey++
                out += Candidate(slot.t, NoteKind.TAP, candidate.role, candidate.strength, true, pairKey = key)
                out += Candidate(slot.t, NoteKind.TAP, candidate.role, candidate.strength, true, pairKey = key)
            } else {
                out += candidate
            }
        }
    }

    /** D-45 重要度公式；樂句看「前面空了 1 拍以上」，前面指預設啟用的點 */
    private fun score(candidates: List<Candidate>) {
        val enabled = candidates.filter { it.enabledByRule }.sortedBy { it.t }
        val times = LongArray(enabled.size) { enabled[it].t }
        val latestEnd = LongArray(enabled.size)
        for (i in enabled.indices) latestEnd[i] = max(if (i > 0) latestEnd[i - 1] else Long.MIN_VALUE, enabled[i].endMs)
        for (candidate in candidates) {
            val before = lowerBound(times, candidate.t) - 1
            val phrase = before < 0 || candidate.t - latestEnd[before] >= config.phraseGapBeats * grid.beatLength(candidate.t)
            candidate.raw = config.weightBeat * grid.beatScore(candidate.t) +
                config.weightStrength * candidate.strength +
                config.weightRole * candidate.role.score +
                config.weightPhrase * (if (phrase) 1.0 else 0.0)
        }
    }

    private class Sections(private val starts: LongArray, private val vocal: BooleanArray) {
        fun isVocal(t: Long): Boolean {
            if (starts.isEmpty()) return false
            val i = (upperBound(starts, t) - 1).coerceAtLeast(0)
            return vocal[i]
        }
    }

    private companion object {
        /** 至少連續 [minRun] 個才換段：太短的一段併進前一段（開頭的併進後一段） */
        fun smooth(labels: BooleanArray, minRun: Int) {
            var i = 0
            while (i < labels.size) {
                var j = i
                while (j < labels.size && labels[j] == labels[i]) j++
                if (j - i < minRun && j - i < labels.size) {
                    val fill = if (i > 0) labels[i - 1] else labels[j]
                    for (k in i until j) labels[k] = fill
                }
                i = j
            }
        }

        fun overlap(spans: List<Pair<Long, Long>>, start: Long, end: Long): Double =
            spans.sumOf { (s, e) -> max(0L, min(end, e) - max(start, s)) }.toDouble()

        /** 這個值在排好的清單裡的百分位：比它小的，加上一樣大的一半（全部一樣大時是 0.5） */
        fun rank(sorted: List<Double>, value: Double): Double {
            if (sorted.isEmpty()) return 0.0
            val below = countBelow(sorted, value, inclusive = false)
            val atOrBelow = countBelow(sorted, value, inclusive = true)
            return (below + 0.5 * (atOrBelow - below)) / sorted.size
        }

        /** 比這個值小的佔多少 */
        fun weakerShare(sorted: List<Double>, value: Double): Double =
            if (sorted.isEmpty()) 0.0 else countBelow(sorted, value, inclusive = false).toDouble() / sorted.size

        private fun countBelow(sorted: List<Double>, value: Double, inclusive: Boolean): Int {
            var low = 0
            var high = sorted.size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (sorted[mid] < value || (inclusive && sorted[mid] == value)) low = mid + 1 else high = mid
            }
            return low
        }

        /** 比這個音低的音佔多少 */
        fun fractionBelow(sorted: List<Int>, midi: Int): Double = sorted.count { it < midi }.toDouble() / sorted.size

        fun nearest(sorted: LongArray, t: Long, reach: Long): Long? {
            val i = lowerBound(sorted, t)
            var best: Long? = null
            for (j in intArrayOf(i - 1, i)) {
                if (j < 0 || j >= sorted.size) continue
                val d = abs(sorted[j] - t)
                if (d <= reach && (best == null || d < abs(best - t))) best = sorted[j]
            }
            return best
        }

        fun lowerBound(sorted: LongArray, t: Long): Int {
            var low = 0
            var high = sorted.size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (sorted[mid] < t) low = mid + 1 else high = mid
            }
            return low
        }

        fun upperBound(sorted: LongArray, t: Long): Int {
            var low = 0
            var high = sorted.size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (sorted[mid] <= t) low = mid + 1 else high = mid
            }
            return low
        }
    }
}
