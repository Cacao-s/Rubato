package com.ruru.rubato.play

import com.ruru.rubato.core.judge.Grade

/**
 * 主題「星軌夜」的配色（design-style〈方向 B〉）。主題包（D-25）做好之前先寫在程式裡；
 * 圖片素材還沒有，節奏點、光暈都先用程式畫的形狀代替。
 */
object StarTrailTheme {
    const val BG_TOP = 0xFF0F1430.toInt()
    const val BG_BOTTOM = 0xFF1E1B45.toInt()
    const val JUDGE_LINE = 0xFFFFF1D6.toInt()

    /** 判定線範圍外：疊一層 38% 的黑，疊在背景圖上面 */
    const val OUTSIDE_SWEEP = 0x61000000
    const val TAP = 0xFFFFE27A.toInt()
    const val HOLD = 0xFF7CC4FF.toInt()
    const val LINE = 0xFFF28BA2.toInt()
    const val PERFECT = 0xFFFFD23F.toInt()
    const val GREAT = 0xFF3DAEFF.toInt()
    const val GOOD = 0xFFF0506E.toInt()
    const val MISS = 0xFF9A9EA8.toInt()
    const val HUD = 0xFFF3EEE6.toInt()
    const val SUBTLE = 0xFFB4B2C8.toInt()
    const val ACCENT = 0xFFFFD23F.toInt()

    /** 下一趟的點：35% 不透明，像還沒亮起來的星 */
    const val NEXT_PASS_ALPHA = 0.35f

    fun gradeColor(grade: Grade): Int = when (grade) {
        Grade.PERFECT -> PERFECT
        Grade.GREAT -> GREAT
        Grade.GOOD -> GOOD
        Grade.MISS -> MISS
    }

    fun gradeText(grade: Grade): String = when (grade) {
        Grade.PERFECT -> "Perfect"
        Grade.GREAT -> "Great"
        Grade.GOOD -> "Good"
        Grade.MISS -> "Miss"
    }
}
