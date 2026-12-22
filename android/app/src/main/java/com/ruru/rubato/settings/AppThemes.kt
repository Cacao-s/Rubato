package com.ruru.rubato.settings

import com.ruru.rubato.R
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.play.ThemeColors

/**
 * App 內有的主題（D-25）：加一套主題就在 [AppTheme.all] 和這裡各加一筆，選單、儲存都不用改。
 * 第一個是預設主題（設定的 `theme_id` 是空的或找不到時用它）。名稱只放在 strings.json，這裡不寫死。
 */
object AppThemes {
    val all: List<ThemeOption> = listOf(
        option(AppTheme.starTrail, R.string.theme_1_name),
        option(AppTheme.firstSnow, R.string.theme_2_name),
    )

    val default: ThemeOption get() = all.first()

    fun byId(id: String?): ThemeOption = all.firstOrNull { it.id == id } ?: default

    private fun option(colors: ThemeColors, nameRes: Int) = ThemeOption(
        id = colors.id,
        nameRes = nameRes,
        backgroundTop = colors.bgTop,
        backgroundBottom = colors.bgBottom,
        tap = colors.tap,
        hold = colors.hold,
        line = colors.line,
    )
}
