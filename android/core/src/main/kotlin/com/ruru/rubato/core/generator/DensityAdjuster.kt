package com.ruru.rubato.core.generator

import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.Density
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.NoteSource
import com.ruru.rubato.core.chart.Sweep
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 整首一次加減（WD-29、D-45、D-59、data-model〈拉桿〉）：
 * - 只動自動產生的點，手動加的點不動（D-59）；套用到整份譜面，含範圍外收起來的（M-26）。
 * - 目標啟用數 ＝ round(倍率 × `density.base`)；照重要度由高到低啟用，啟用時先試原本的 x，衝突才重新擺，放不下就跳過。
 * - 往下拉時，1.0 倍有點的每 2 拍至少留 1 個，除非拉到最低。
 * - 長按、畫線整條一起啟用、停用。
 * 每次都從頭照重要度算，所以同一個倍率一定得到同一組點；拉回 1.0 倍就是剛產生的那一份。
 */
object DensityAdjuster {
    const val MIN_VALUE = 0.5
    const val MAX_VALUE = 2.0

    /** 拉桿拉到 [value]（0.5～2.0，取 1 位小數） */
    fun apply(chart: Chart, value: Double, config: GeneratorConfig = GeneratorConfig()): Chart {
        require(value in MIN_VALUE..MAX_VALUE) { "density value must be $MIN_VALUE..$MAX_VALUE: $value" }
        val rounded = round1(value)
        val manual = chart.notes.filter { it.source == NoteSource.MANUAL }
        val auto = chart.notes.filter { it.source == NoteSource.AUTO }
        val grid = if (chart.timing.beats.size >= 2) BeatIndex(chart.timing.beats.toLongArray()) else null
        val adjusted = select(chart.sweep, grid, manual.filter { it.enabled }, auto, chart.density.base, rounded, config)
        return chart.copy(
            density = Density(rounded, chart.density.base),
            notes = (manual + adjusted).sortedWith(NOTE_ORDER),
        )
    }

    /**
     * [fixed] 是不能動、已經在畫面上的點；回傳 [adjustable] 每個點調整後的樣子（順序不變）。
     * [base] 是 1.0 倍時要啟用幾個。
     */
    internal fun select(
        sweep: Sweep,
        grid: BeatIndex?,
        fixed: List<Note>,
        adjustable: List<Note>,
        base: Int,
        value: Double,
        config: GeneratorConfig,
    ): List<Note> {
        val placer = Placer(NotePlacement(sweep), config.placement)
        fixed.forEach { placer.add(it) }
        val target = (value * base).roundToInt()
        val ranked = adjustable.indices.sortedWith(
            compareByDescending<Int> { adjustable[it].importance ?: 0.0 }
                .thenBy { adjustable[it].t }
                .thenBy { adjustable[it].x },
        )
        val result = adjustable.map { it.withEnabled(false) }.toMutableList()
        val goal = if (value >= 1.0) target else base
        var count = 0
        for (i in ranked) {
            if (count >= goal) break
            val on = adjustable[i].withEnabled(true)
            val note = if (placer.check(on) == null) on else placer.best(NoteSpec.of(on))
            if (note != null) {
                placer.add(note)
                result[i] = note
                count++
            }
        }
        if (count > target) {
            val windowOf = { note: Note ->
                if (grid != null) floor(grid.position(note.t.toDouble()) / config.floorWindowBeats).toLong() else note.t / 1000
            }
            val perWindow = HashMap<Long, Int>()
            for (note in result) if (note.enabled) perWindow.merge(windowOf(note), 1, Int::plus)
            val keepFloor = value > MIN_VALUE + 1e-9
            for (i in ranked.asReversed()) {
                if (count <= target) break
                val note = result[i]
                if (!note.enabled) continue
                val window = windowOf(note)
                if (keepFloor && perWindow.getValue(window) <= 1) continue
                result[i] = note.withEnabled(false)
                perWindow[window] = perWindow.getValue(window) - 1
                count--
            }
        }
        return result
    }
}
