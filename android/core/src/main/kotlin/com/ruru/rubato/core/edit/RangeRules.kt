package com.ruru.rubato.core.edit

import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.generator.ChartGenerator
import com.ruru.rubato.core.generator.TimeSpan

/** 改範圍（S31）拖出來的結果，怎麼處理 */
sealed interface RangePlan {
    /** 範圍不合規定（太短、太長、開始在 0 之前） */
    class Invalid(val problem: RangeProblem) : RangePlan

    /** 範圍沒變 */
    data object Unchanged : RangePlan

    /**
     * 不用分析：只需要收起來、放回來，馬上完成（`ChartEditing.withRange`）。
     * [hidden] 是收起來的點數、[returning] 是回來的點數（範圍內啟用中的點，不含畫線、長按的個別點，各算一個）。
     */
    class Immediate(val hidden: Int, val returning: Int) : RangePlan

    /** 放寬到沒產生過的地方，要先分析 [missing] 這些時段再 `ChartGenerator.extend`（可能左右各一段） */
    class NeedAnalysis(val missing: List<TimeSpan>, val hidden: Int, val returning: Int) : RangePlan

    /** 找不到音樂，不能放寬到沒產生過的地方（F6）：[reachable] 是之前產生過的範圍 */
    class NoMusic(val missing: List<TimeSpan>, val reachable: TimeSpan?) : RangePlan
}

enum class RangeProblem(val message: String) {
    TOO_SHORT("範圍最短 10 秒"),
    TOO_LONG("範圍最長 5 分鐘"),
    BEFORE_START("開始時間不能小於 0"),
    BEYOND_SONG("結束時間超過這首歌"),
}

/**
 * 改範圍的規則（F1 範圍最長 5 分鐘、最短 10 秒；F6、WD-31、M-13、M-14）。
 * - 縮短：範圍外的點收起來不刪；放寬到以前產生過（`analyzed`）的範圍內，收起來的點回來。
 * - 放寬到沒產生過的地方：要有音樂，先分析新段落。找不到音樂時只能縮短，或放寬到之前產生過的範圍。
 */
object RangeRules {
    const val MIN_LENGTH_MS = 10_000L
    const val MAX_LENGTH_MS = 300_000L

    fun validate(startMs: Long, endMs: Long, songDurationMs: Long? = null): RangeProblem? = when {
        startMs < 0 -> RangeProblem.BEFORE_START
        endMs - startMs < MIN_LENGTH_MS -> RangeProblem.TOO_SHORT
        endMs - startMs > MAX_LENGTH_MS -> RangeProblem.TOO_LONG
        songDurationMs != null && endMs > songDurationMs -> RangeProblem.BEYOND_SONG
        else -> null
    }

    fun plan(
        chart: Chart,
        oldStartMs: Long,
        oldEndMs: Long,
        newStartMs: Long,
        newEndMs: Long,
        hasMusic: Boolean,
        songDurationMs: Long? = null,
    ): RangePlan {
        validate(newStartMs, newEndMs, if (hasMusic) songDurationMs else null)?.let { return RangePlan.Invalid(it) }
        if (newStartMs == oldStartMs && newEndMs == oldEndMs) return RangePlan.Unchanged
        val missing = ChartGenerator.missingSpans(chart, newStartMs, newEndMs)
        if (missing.isNotEmpty() && !hasMusic) {
            return RangePlan.NoMusic(missing, reachableSpan(chart, oldStartMs))
        }
        val enabled = chart.notes.filter { it.enabled }
        val hidden = enabled.count { it.t in oldStartMs until oldEndMs && it.t !in newStartMs until newEndMs }
        val returning = enabled.count { it.t in newStartMs until newEndMs && it.t !in oldStartMs until oldEndMs }
        return if (missing.isEmpty()) RangePlan.Immediate(hidden, returning) else RangePlan.NeedAnalysis(missing, hidden, returning)
    }

    /** 之前產生過的範圍裡，包住 [aroundMs] 的那一段（相連的 `analyzed` 合成一段）；找不到音樂時最多放寬到這裡 */
    fun reachableSpan(chart: Chart, aroundMs: Long): TimeSpan? {
        val spans = chart.analyzed.sortedBy { it.startMs }
        val merged = ArrayList<TimeSpan>()
        for (span in spans) {
            val last = merged.lastOrNull()
            if (last != null && span.startMs <= last.endMs) {
                merged[merged.lastIndex] = TimeSpan(last.startMs, maxOf(last.endMs, span.endMs))
            } else {
                merged += TimeSpan(span.startMs, span.endMs)
            }
        }
        return merged.firstOrNull { aroundMs >= it.startMs && aroundMs < it.endMs }
    }

    /** 說明那一行（S31），依拖出來的結果即時改寫 */
    fun describe(plan: RangePlan): String = when (plan) {
        is RangePlan.Invalid -> plan.problem.message
        RangePlan.Unchanged -> "範圍沒有變"
        is RangePlan.Immediate -> when {
            plan.hidden > 0 && plan.returning > 0 -> "範圍外的 ${plan.hidden} 個點會收起來，收起來的 ${plan.returning} 個點會回來"
            plan.hidden > 0 -> "範圍外的 ${plan.hidden} 個點會收起來，放寬時會回來"
            plan.returning > 0 -> "收起來的 ${plan.returning} 個點會回來"
            else -> "沒有點受影響"
        }
        is RangePlan.NeedAnalysis -> "新增 ${plan.missing.joinToString("、") { "${clock(it.startMs)}～${clock(it.endMs)}" }}，自動產生" +
            if (plan.hidden > 0) "；範圍外的 ${plan.hidden} 個點會收起來" else ""
        is RangePlan.NoMusic -> "找不到音樂：只能縮短，或放寬到之前產生過的範圍" +
            (plan.reachable?.let { "（${clock(it.startMs)}～${clock(it.endMs)}）" } ?: "")
    }

    private fun clock(ms: Long): String = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

    /** 手動加的、玩家改過的點在放寬後一個都不動（WD-31）；這裡只是給測試和畫面用的計數 */
    fun manualCount(chart: Chart): Int = chart.notes.count { it.source == NoteSource.MANUAL }
}
