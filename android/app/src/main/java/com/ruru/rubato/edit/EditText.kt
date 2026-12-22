package com.ruru.rubato.edit

import android.content.res.Resources
import com.ruru.rubato.R
import com.ruru.rubato.core.edit.AddRejection
import com.ruru.rubato.core.edit.RangePlan
import com.ruru.rubato.core.edit.RangeProblem
import com.ruru.rubato.core.edit.SnapDivision

/**
 * 還沒套上語言的一句話：控制器只記字串資源和參數，畫面用目前的語言換成文字（App 內切語言後，舊的 Context 不一定跟著換）。
 */
class UiText(val resId: Int, val args: List<Any> = emptyList()) {
    fun resolve(resources: Resources): String =
        resources.getString(resId, *args.map { if (it is UiText) it.resolve(resources) else it }.toTypedArray())
}

fun AddRejection.text(): UiText = UiText(
    when (this) {
        AddRejection.DUPLICATE -> R.string.s8_reject_duplicate
        AddRejection.OUT_OF_RANGE -> R.string.s8_reject_out_of_range
        AddRejection.COVERED_BY_LONG -> R.string.s8_reject_covered_by_long
        AddRejection.COVERS_OTHERS -> R.string.s8_reject_covers_others
        AddRejection.TOO_CLOSE -> R.string.s8_reject_too_close
        AddRejection.TOO_MANY_SIMULTANEOUS -> R.string.s8_reject_too_many
        AddRejection.FLAT_LINE -> R.string.s8_reject_flat_line
    },
)

fun RangeProblem.text(): UiText = UiText(
    when (this) {
        RangeProblem.TOO_SHORT -> R.string.s31_problem_too_short
        RangeProblem.TOO_LONG -> R.string.s31_problem_too_long
        RangeProblem.BEFORE_START -> R.string.s31_problem_before_start
        RangeProblem.BEYOND_SONG -> R.string.s31_problem_beyond_song
    },
)

val SnapDivision.labelRes: Int
    get() = when (this) {
        SnapDivision.OFF -> R.string.s8_snap_off
        SnapDivision.WHOLE -> R.string.s8_snap_whole
        SnapDivision.HALF -> R.string.s8_snap_half
        SnapDivision.THIRD -> R.string.s8_snap_third
        SnapDivision.QUARTER -> R.string.s8_snap_quarter
    }

/** S31 說明那一行，依拖出來的結果即時改寫（design S31） */
fun describeRange(resources: Resources, plan: RangePlan): String = when (plan) {
    is RangePlan.Invalid -> plan.problem.text().resolve(resources)
    RangePlan.Unchanged -> resources.getString(R.string.s31_plan_unchanged)
    is RangePlan.Immediate -> when {
        plan.hidden > 0 && plan.returning > 0 -> resources.getString(R.string.s31_plan_hidden_returning, plan.hidden, plan.returning)
        plan.hidden > 0 -> resources.getString(R.string.s31_plan_hidden, plan.hidden)
        plan.returning > 0 -> resources.getString(R.string.s31_plan_returning, plan.returning)
        else -> resources.getString(R.string.s31_plan_none)
    }
    is RangePlan.NeedAnalysis -> {
        val spans = plan.missing.map { span(resources, it.startMs, it.endMs) }
            .reduceOrNull { list, next -> resources.getString(R.string.s31_span_join, list, next) }
            .orEmpty()
        if (plan.hidden > 0) resources.getString(R.string.s31_plan_new_hidden, spans, plan.hidden) else resources.getString(R.string.s31_plan_new, spans)
    }
    is RangePlan.NoMusic -> plan.reachable?.let {
        resources.getString(R.string.s31_plan_no_music_reach, minuteSecond(it.startMs), minuteSecond(it.endMs))
    } ?: resources.getString(R.string.s31_plan_no_music)
}

private fun span(resources: Resources, startMs: Long, endMs: Long): String =
    resources.getString(R.string.s31_span, minuteSecond(startMs), minuteSecond(endMs))

/** 「分:秒」，S31 說明和範圍那幾行用 */
fun minuteSecond(ms: Long): String = "%d:%02d".format(java.util.Locale.US, ms / 60_000, ms / 1000 % 60)
