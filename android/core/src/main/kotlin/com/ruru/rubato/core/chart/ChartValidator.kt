package com.ruru.rubato.core.chart

import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.firstFlatSegment

/** 讀進來時的檢查（data-model〈譜面 JSON〉「讀進來時要檢查」；存檔、匯入、還原共用） */
object ChartValidator {
    /** 物件數上限（data-model：以 10 分鐘估，範圍定 5 分鐘後保留） */
    const val MAX_NOTES = 20_000

    const val MAX_TIME_MS = 1_000_000_000L

    private const val MAX_REPORTED = 20

    /** 有問題就丟例外：`geo` 太新是 [ChartTooNewException]，其他是 [ChartFormatException] */
    fun requireValid(chart: Chart) {
        if (chart.geometryVersion > Geometry.VERSION) {
            throw ChartTooNewException("geo", chart.geometryVersion, Geometry.VERSION)
        }
        val problems = problems(chart)
        if (problems.isNotEmpty()) {
            throw ChartFormatException(problems.take(MAX_REPORTED).joinToString("; "))
        }
    }

    /** 不看範圍的檢查；回傳每一條問題，沒問題是空清單 */
    fun problems(chart: Chart): List<String> = buildList {
        if (chart.geometryVersion < 1) add("geo must be >= 1")
        if (chart.geometryVersion > Geometry.VERSION) add("geo ${chart.geometryVersion} is newer than ${Geometry.VERSION}")

        val timing = chart.timing
        if (!(timing.bpm > 0)) add("timing.bpm must be > 0")
        if (timing.beats.zipWithNext().any { (a, b) -> b <= a }) add("timing.beats must be strictly increasing")
        if (timing.bars.zipWithNext().any { (a, b) -> b <= a }) add("timing.bars must be strictly increasing")
        if (timing.bars.any { it !in timing.beats.indices }) add("timing.bars must index into timing.beats")

        val sweep = chart.sweep
        if (sweep.periodMs <= 0) add("sweep.periodMs must be > 0")
        if (!(sweep.yTop >= 0.0 && sweep.yTop < sweep.yBot && sweep.yBot <= 1.0)) {
            add("sweep needs 0 <= yTop < yBot <= 1")
        }

        if (!(chart.density.value in 0.5..2.0)) add("density.value must be 0.5..2.0")
        if (chart.density.base < 0) add("density.base must be >= 0")

        chart.analyzed.forEachIndexed { i, span ->
            if (span.startMs < 0 || span.endMs <= span.startMs) add("analyzed[$i] needs 0 <= startMs < endMs")
        }
        chart.analyzed.zipWithNext().forEachIndexed { i, (a, b) ->
            if (b.startMs < a.endMs) add("analyzed[${i + 1}] must start after analyzed[$i] ends")
        }

        if (!timesAreSane(chart)) {
            add("a time value is out of range")
            return@buildList
        }

        if (chart.notes.size > MAX_NOTES) add("too many notes: ${chart.notes.size} > $MAX_NOTES")
        chart.notes.forEachIndexed { i, note ->
            noteProblems(note, chart.analyzed, chart.sweep).forEach { add("notes[$i]: $it") }
        }
    }

    private fun timesAreSane(chart: Chart): Boolean {
        fun sane(t: Long) = t in -MAX_TIME_MS..MAX_TIME_MS
        return sane(chart.sweep.periodMs) && sane(chart.sweep.originMs) &&
            chart.timing.beats.all(::sane) &&
            chart.analyzed.all { sane(it.startMs) && sane(it.endMs) } &&
            chart.notes.all { note ->
                sane(note.t) && when (note) {
                    is TapNote -> true
                    is HoldNote -> sane(note.durationMs)
                    is LineNote -> note.points.all { sane(it.t) }
                }
            }
    }

    /**
     * 要看範圍的檢查（匯入、存檔時用）：範圍落在已分析的時段裡、範圍內至少 1 個啟用的點、
     * 同時最多 10 個（WD-09）。
     */
    fun rangeProblems(chart: Chart, rangeStartMs: Long, rangeEndMs: Long): List<String> = buildList {
        if (rangeStartMs < 0 || rangeEndMs <= rangeStartMs) {
            add("range needs 0 <= start < end")
            return@buildList
        }
        if (!isCovered(chart.analyzed, rangeStartMs, rangeEndMs)) add("range is not inside the analyzed spans")
        val playable = chart.playableNotes(rangeStartMs, rangeEndMs)
        if (playable.isEmpty()) add("no enabled note in range")
        val simultaneous = ChartStats.maxSimultaneous(playable)
        if (simultaneous > ChartStats.MAX_SIMULTANEOUS_MANUAL) {
            add("too many simultaneous notes: $simultaneous > ${ChartStats.MAX_SIMULTANEOUS_MANUAL}")
        }
    }

    private fun noteProblems(note: Note, analyzed: List<AnalyzedSpan>, sweep: Sweep): List<String> = buildList {
        if (note.t < 0) add("t must be >= 0")
        if (!(note.x in 0.0..1.0)) add("x must be 0..1")
        when (note) {
            is TapNote -> Unit
            is HoldNote -> if (note.durationMs <= 0) add("hold d must be > 0")
            is LineNote -> {
                if (note.points.isEmpty()) add("line p needs at least 1 point")
                var previous = note.t
                for (point in note.points) {
                    if (point.t <= previous) {
                        add("line p times must be strictly increasing and after t")
                        break
                    }
                    previous = point.t
                }
                if (note.points.any { !(it.x in 0.0..1.0) }) add("line p x must be 0..1")
                if (note.points.isNotEmpty() && note.points.all { it.x in 0.0..1.0 } && sweep.periodMs > 0 && sweep.yTop < sweep.yBot) {
                    val flat = note.firstFlatSegment(sweep)
                    if (flat >= 0) add("line segment $flat is flatter than ${Geometry.LINE_MIN_ANGLE_DEG} degrees")
                }
            }
        }
        when (note.source) {
            NoteSource.AUTO -> {
                val importance = note.importance
                if (importance == null) add("auto note needs i") else if (!(importance in 0.0..1.0)) add("i must be 0..1")
            }
            NoteSource.MANUAL -> if (!note.enabled) add("manual note must be on")
        }
        if (analyzed.none { note.t >= it.startMs && note.t <= it.endMs }) add("t is outside the analyzed spans")
    }

    private fun isCovered(spans: List<AnalyzedSpan>, startMs: Long, endMs: Long): Boolean {
        var covered = startMs
        for (span in spans.sortedBy { it.startMs }) {
            if (span.startMs > covered) break
            if (span.endMs > covered) covered = span.endMs
            if (covered >= endMs) return true
        }
        return covered >= endMs
    }
}
