package com.ruru.rubato.core.chart

/**
 * 譜面（data-model〈譜面 JSON〉，D-11、D-12）。讀進來的一律是目前的格式版本（舊版在 [ChartJson.decode] 升級，M-17），
 * 所以不帶 `v`；`geometryVersion` 是寫進檔案的 `geo`。
 */
data class Chart(
    val geometryVersion: Int,
    val timing: Timing,
    val sweep: Sweep,
    val density: Density,
    val analyzed: List<AnalyzedSpan>,
    val notes: List<Note>,
) {
    /** 範圍內、啟用中的點（M-13：用開始時間 `t` 判斷，範圍是 [startMs, endMs)），遊玩、計分、難度都只看這些 */
    fun playableNotes(rangeStartMs: Long, rangeEndMs: Long): List<Note> =
        notes.filter { it.enabled && it.t >= rangeStartMs && it.t < rangeEndMs }

    /**
     * The chart for a copy of the song in which every moment comes [offsetMs] later.
     * What would come before the beginning of that copy is left out.
     */
    fun shifted(offsetMs: Long): Chart = copy(
        timing = timing.copy(beats = timing.beats.map { it + offsetMs }),
        sweep = sweep.copy(originMs = sweep.originMs + offsetMs),
        analyzed = analyzed.mapNotNull { span ->
            val end = span.endMs + offsetMs
            if (end <= 0) null else span.copy(startMs = maxOf(span.startMs + offsetMs, 0), endMs = end)
        },
        notes = notes.mapNotNull { if (it.t + offsetMs < 0) null else it.shifted(offsetMs) },
    )
}

/** 節拍格線 `timing`（D-12、D-41、D-49） */
data class Timing(
    val bpm: Double,
    val variable: Boolean,
    val beats: List<Long>,
    val bars: List<Int>,
)

/** 判定線 `sweep`（D-47）：一趟幾毫秒、起點（歌曲的絕對時間）、上下界、第一趟方向 */
data class Sweep(
    val periodMs: Long,
    val originMs: Long,
    val yTop: Double,
    val yBot: Double,
    val firstDir: SweepDirection,
    /** Chosen by the player for one game; a level file does not carry it. */
    val speed: PlaySpeed = PlaySpeed.NORMAL,
) {
    /** Length of one pass at the chosen speed. */
    val passMs: Double get() = periodMs / speed.factor
}

/** How fast the judgement line moves. [percent] is what the database stores. */
enum class PlaySpeed(val percent: Int) {
    NORMAL(100),
    FAST(150),
    DOUBLE(200);

    val factor: Double get() = percent / 100.0

    companion object {
        fun of(percent: Long?): PlaySpeed? = entries.firstOrNull { it.percent.toLong() == percent }
    }
}

enum class SweepDirection(val code: String) {
    DOWN("down"),
    UP("up");

    val opposite: SweepDirection get() = if (this == DOWN) UP else DOWN

    companion object {
        fun fromCode(code: String): SweepDirection? = entries.firstOrNull { it.code == code }
    }
}

/** 整首加減拉桿 `density`（D-45）：倍率 0.5～2.0、1.0 倍時的自動物件數 */
data class Density(
    val value: Double,
    val base: Int,
)

/** 已分析的時段（M-14）：每段記產生器版本 `gen` 與門檻設定版本 `cfg` */
data class AnalyzedSpan(
    val startMs: Long,
    val endMs: Long,
    val gen: String,
    val cfg: Int,
)

enum class NoteKind(val code: String) {
    TAP("tap"),
    HOLD("hold"),
    LINE("line");

    companion object {
        fun fromCode(code: String): NoteKind? = entries.firstOrNull { it.code == code }
    }
}

/** 節奏點來源（M-11）：自動產生或玩家手動加 */
enum class NoteSource(val code: String) {
    AUTO("auto"),
    MANUAL("manual");

    companion object {
        fun fromCode(code: String): NoteSource? = entries.firstOrNull { it.code == code }
    }
}

/**
 * 節奏點。`t` 是判定時間（畫線是線頭），`x` 是遊玩區寬度的 0～1（D-13）；高度不存，由判定線決定（D-47）。
 * `importance` 只有自動產生的點有（D-45），手動的是 null；手動的 `enabled` 一律 true。
 */
sealed interface Note {
    val t: Long
    val x: Double
    val source: NoteSource
    val importance: Double?
    val enabled: Boolean
    val kind: NoteKind

    /** 判定結束的時間：點擊是 `t`，長按是 `t + d`，畫線是最後一個點 */
    val endMs: Long

    /** 判定單位數（F4）：點擊、長按 1 個，畫線 1 ＋ 後面的點數 */
    val unitCount: Int
}

data class TapNote(
    override val t: Long,
    override val x: Double,
    override val source: NoteSource = NoteSource.AUTO,
    override val importance: Double? = null,
    override val enabled: Boolean = true,
) : Note {
    override val kind: NoteKind get() = NoteKind.TAP
    override val endMs: Long get() = t
    override val unitCount: Int get() = 1
}

data class HoldNote(
    override val t: Long,
    override val x: Double,
    val durationMs: Long,
    override val source: NoteSource = NoteSource.AUTO,
    override val importance: Double? = null,
    override val enabled: Boolean = true,
) : Note {
    override val kind: NoteKind get() = NoteKind.HOLD
    override val endMs: Long get() = t + durationMs
    override val unitCount: Int get() = 1
}

/** 畫線：線頭在 (`t`, `x`)，`points` 是線頭之後的點，時間嚴格遞增 */
data class LineNote(
    override val t: Long,
    override val x: Double,
    val points: List<LinePoint>,
    override val source: NoteSource = NoteSource.AUTO,
    override val importance: Double? = null,
    override val enabled: Boolean = true,
) : Note {
    override val kind: NoteKind get() = NoteKind.LINE
    override val endMs: Long get() = points.lastOrNull()?.t ?: t
    override val unitCount: Int get() = 1 + points.size
}

data class LinePoint(val t: Long, val x: Double)

fun Note.shifted(offsetMs: Long): Note = when (this) {
    is TapNote -> copy(t = t + offsetMs)
    is HoldNote -> copy(t = t + offsetMs)
    is LineNote -> copy(t = t + offsetMs, points = points.map { it.copy(t = it.t + offsetMs) })
}

/** 一串節奏點的判定單位總數 N（data-model〈判定單位、分數、評級、連擊〉） */
fun List<Note>.unitCount(): Int = sumOf { it.unitCount }
