package com.ruru.rubato.settings

import com.ruru.rubato.R
import com.ruru.rubato.play.StarTrailTheme

/**
 * App 內有的主題（D-25）。目前只有「星軌夜」；加一套主題就在清單加一筆，選單、儲存都不用改。
 * 第一個是預設主題（設定的 `theme_id` 是空的或找不到時用它）。
 */
object AppThemes {
    val all: List<ThemeOption> = listOf(
        ThemeOption(
            id = "star_trail",
            nameRes = R.string.theme_star_trail,
            backgroundTop = StarTrailTheme.BG_TOP,
            backgroundBottom = StarTrailTheme.BG_BOTTOM,
            tap = StarTrailTheme.TAP,
            hold = StarTrailTheme.HOLD,
            line = StarTrailTheme.LINE,
        ),
    )

    val default: ThemeOption get() = all.first()

    fun byId(id: String?): ThemeOption = all.firstOrNull { it.id == id } ?: default
}
