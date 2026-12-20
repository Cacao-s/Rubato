package com.ruru.rubato.core.chart

import java.util.PriorityQueue

/** 清單要顯示的衍生欄位（`game.tap_count` 等，data-model〈難度與衍生欄位〉）；輸入是範圍內、啟用中的點 */
data class NoteCounts(val tap: Int, val hold: Int, val line: Int)

object ChartStats {
    /** 同一組「同時按下」的時間窗（data-model〈最多同時幾個點〉） */
    const val SIMULTANEOUS_WINDOW_MS = 30L

    /** 自動產生同一時間最多 2 個點、手動最多 10 個（D-61、WD-09） */
    const val MAX_SIMULTANEOUS_AUTO = 2
    const val MAX_SIMULTANEOUS_MANUAL = 10

    fun counts(notes: List<Note>): NoteCounts = NoteCounts(
        tap = notes.count { it is TapNote },
        hold = notes.count { it is HoldNote },
        line = notes.count { it is LineNote },
    )

    /**
     * 最多同時幾個點（`max_simul`）：
     * 按下的時刻照時間排，從第一個開始，30 ms 內的按下算同一組；
     * 一組的同時點數 ＝ 組內的按下數 ＋ 組開始時還按著的長按（`t < 組開始 ≤ t + d`）和畫線（`t < 組開始 ≤ 最後一個點`）。
     * 沒有點時是 0。
     */
    fun maxSimultaneous(notes: List<Note>): Int {
        if (notes.isEmpty()) return 0
        val presses = notes.sortedBy { it.t }
        val longOnes = notes.filter { it !is TapNote }.sortedBy { it.t }
        val activeEnds = PriorityQueue<Long>()
        var longIndex = 0
        var best = 0
        var i = 0
        while (i < presses.size) {
            val groupStart = presses[i].t
            var j = i
            while (j < presses.size && presses[j].t - groupStart <= SIMULTANEOUS_WINDOW_MS) j++
            while (longIndex < longOnes.size && longOnes[longIndex].t < groupStart) {
                activeEnds.add(longOnes[longIndex].endMs)
                longIndex++
            }
            while (activeEnds.isNotEmpty() && activeEnds.peek() < groupStart) activeEnds.poll()
            best = maxOf(best, (j - i) + activeEnds.size)
            i = j
        }
        return best
    }
}
