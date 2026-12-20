package com.ruru.rubato.core.judge

import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.Sweep

/** 一局判定完的結果 */
data class JudgeResult(
    /** 每個判定單位一筆，照定下來的順序 */
    val judgments: List<Judgment>,
    /** 判定單位總數 N */
    val unitCount: Int,
) {
    fun gradeOf(noteIndex: Int, pointIndex: Int = 0): Grade? =
        judgments.lastOrNull { it.noteIndex == noteIndex && it.pointIndex == pointIndex }?.grade

    fun count(grade: Grade): Int = judgments.count { it.grade == grade }
}

object Judge {
    /**
     * 純函式版的判定：照順序餵完觸控事件，再把整局收尾（見 [JudgeSession]）。
     * @param notes 要玩的節奏點；結果的 `noteIndex` 是這個清單的索引
     * @param events 照發生順序的觸控事件
     */
    fun judge(
        notes: List<Note>,
        sweep: Sweep,
        events: List<TouchEvent>,
        config: JudgeConfig = JudgeConfig(),
    ): JudgeResult {
        val session = JudgeSession(notes, sweep, config)
        for (event in events) session.onTouch(event)
        session.finish()
        return JudgeResult(session.judgments.toList(), session.unitCount)
    }
}
