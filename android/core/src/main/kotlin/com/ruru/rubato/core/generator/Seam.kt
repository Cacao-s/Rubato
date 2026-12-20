package com.ruru.rubato.core.generator

import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.Timing
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 改範圍的拍子格線接縫（WD-31、tech-analysis〈改範圍接縫〉）。
 * - 新段緊接著舊段：重疊區（接縫前後 4 拍）新舊拍點差 20 ms 以內，就用新的拍點接在舊格線後面；
 *   對不上就以舊格線的拍長繼續推。小節頭照舊格線的相位往下數。
 * - 新段不和舊段相連：照新的分析，前後多帶 4 拍。
 * - 舊段範圍裡的拍點不動；新段裡原本只是舊段多帶的那幾拍，換成新的。
 */
internal object Seam {
    fun mergeTiming(chart: Chart, span: TimeSpan, input: AnalysisInput, config: GeneratorConfig): Timing {
        val old = chart.timing.beats
        val oldBars = chart.timing.bars.map { old[it] }.toSet()
        val (fresh, freshBars) = songBeats(input)
        val pad = config.seamPadBeats
        val joinsLeft = chart.analyzed.any { it.endMs == span.startMs }
        val joinsRight = chart.analyzed.any { it.startMs == span.endMs }
        val kept = old.filter { it <= span.startMs || it >= span.endMs }
        val before = kept.filter { it <= span.startMs }
        val after = kept.filter { it >= span.endMs }

        val gap: List<Long>
        val gapBars: Set<Long>
        val interval: Double
        when {
            joinsLeft && before.size >= 2 -> {
                interval = medianInterval(before.takeLast(5))
                val last = before.last()
                val extra = if (joinsRight) 0 else pad
                gap = if (aligned(fresh, old, span.startMs, pad * interval, config.seamBeatToleranceMs)) {
                    takeThrough(fresh.filter { it > last + interval / 2 }, span.endMs, extra)
                } else {
                    extrapolate(last, interval, span.endMs, extra)
                }
                val barAt = before.indexOfLast { it in oldBars }
                gapBars = if (barAt < 0) {
                    freshBars
                } else {
                    gap.filterIndexed { k, _ -> (before.size - 1 - barAt + k + 1) % BEATS_PER_BAR == 0 }.toSet()
                }
            }
            joinsRight && after.size >= 2 -> {
                interval = medianInterval(after.take(5))
                val first = after.first()
                val extra = if (joinsLeft) 0 else pad
                gap = if (aligned(fresh, old, span.endMs, pad * interval, config.seamBeatToleranceMs)) {
                    takeThrough(fresh.filter { it < first - interval / 2 }.reversed(), span.startMs, extra, forward = false).reversed()
                } else {
                    extrapolate(first, -interval, span.startMs, extra).reversed()
                }
                val barAt = after.indexOfFirst { it in oldBars }
                gapBars = if (barAt < 0) {
                    freshBars
                } else {
                    gap.filterIndexed { k, _ -> (barAt + gap.size - k) % BEATS_PER_BAR == 0 }.toSet()
                }
            }
            else -> {
                if (fresh.size < 2) throw NoRhythmException("no beat in ${span.startMs}..${span.endMs}")
                interval = medianInterval(fresh)
                val first = fresh.indexOfFirst { it >= span.startMs }.let { if (it < 0) fresh.size else it }
                val last = fresh.indexOfLast { it < span.endMs }
                if (last < first) throw NoRhythmException("no beat in ${span.startMs}..${span.endMs}")
                gap = fresh.subList(maxOf(0, first - pad), minOf(fresh.size - 1, last + pad) + 1)
                gapBars = freshBars
            }
        }

        // 不和留下來的舊拍點擠在一起（兩邊都相連、或附近有別的時段多帶的拍）
        val tooClose = interval / 2
        val added = gap.filter { g -> g >= 0 && kept.none { abs(it - g) < tooClose } }
        val merged = (kept + added).sorted()
        val barTimes = oldBars.filter { it in kept }.toSet() + gapBars.filter { it in added }
        return Timing(chart.timing.bpm, chart.timing.variable, merged, merged.indices.filter { merged[it] in barTimes })
    }

    private const val BEATS_PER_BAR = 4

    /** 接縫前後 [reachMs] 內，新的拍點到最近舊拍點的距離取中位數，≤ [toleranceMs] 就算對得上 */
    private fun aligned(fresh: List<Long>, old: List<Long>, seam: Long, reachMs: Double, toleranceMs: Long): Boolean {
        val near = fresh.filter { abs(it - seam) <= reachMs }
        val oldNear = old.filter { abs(it - seam) <= reachMs + toleranceMs }
        if (near.isEmpty() || oldNear.isEmpty()) return false
        val diffs = near.map { n -> oldNear.minOf { abs(it - n) } }.sorted()
        return diffs[diffs.size / 2] <= toleranceMs
    }

    /** [beats] 照順序取到越過 [limit] 為止，越過之後再多取 [extra] 個 */
    private fun takeThrough(beats: List<Long>, limit: Long, extra: Int, forward: Boolean = true): List<Long> {
        val result = ArrayList<Long>()
        var beyond = 0
        for (beat in beats) {
            val past = if (forward) beat >= limit else beat < limit
            if (past) {
                if (beyond >= extra) break
                beyond++
            }
            result += beat
        }
        return result
    }

    /** 從 [from] 每次加 [step]（負的往回推），到越過 [limit] 再多 [extra] 拍 */
    private fun extrapolate(from: Long, step: Double, limit: Long, extra: Int): List<Long> {
        val result = ArrayList<Long>()
        var k = 1
        var beyond = 0
        while (true) {
            val t = (from + k * step).roundToLong()
            val past = if (step > 0) t >= limit else t < limit
            if (past) {
                if (beyond >= extra || t < 0) break
                beyond++
            }
            result += t
            k++
        }
        return result
    }

    private fun medianInterval(beats: List<Long>): Double {
        val intervals = beats.zipWithNext { a, b -> (b - a).toDouble() }.sorted()
        return intervals[intervals.size / 2]
    }
}
