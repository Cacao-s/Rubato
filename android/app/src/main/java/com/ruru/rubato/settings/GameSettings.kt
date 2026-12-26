package com.ruru.rubato.settings

import androidx.core.os.LocaleListCompat
import com.ruru.rubato.core.chart.PlaySpeed

/** 語言選項（design S9、D-27、D-69）。[tag] 是 BCP 47，空字串是跟隨系統 */
enum class AppLanguage(val code: String, val tag: String) {
    SYSTEM("system", ""),
    ZH_HANT("zh-Hant", "zh-Hant"),
    EN("en", "en"),
    ;

    fun toLocales(): LocaleListCompat = LocaleListCompat.forLanguageTags(tag)

    companion object {
        fun fromCode(code: String?): AppLanguage = entries.firstOrNull { it.code == code } ?: SYSTEM

        /**
         * 目前 App 套用的語言：沒設定是跟隨系統；設成中文一律算繁體（簡體中文的手機顯示繁體，D-69）。
         * Android 13 以上玩家可能在系統設定改過，所以以系統現在的值為準（data-model〈settings〉）。
         */
        fun fromLocales(locales: LocaleListCompat): AppLanguage {
            if (locales.isEmpty) return SYSTEM
            return when (locales[0]?.language) {
                "zh" -> ZH_HANT
                "en" -> EN
                else -> SYSTEM
            }
        }
    }
}

/** 一套主題在選單裡長什麼樣（design S9：背景加三種節奏點的樣本）。顏色是 ARGB */
data class ThemeOption(
    val id: String,
    val nameRes: Int,
    val backgroundTop: Int,
    val backgroundBottom: Int,
    val tap: Int,
    val hold: Int,
    val line: Int,
)

/** 跟著備份的遊戲設定（data-model `settings` 表，design S9 左欄） */
data class GameSettings(
    val language: AppLanguage = AppLanguage.SYSTEM,
    val themeId: String? = null,
    val hitSound: Boolean = true,
    val hitSoundBluetooth: Boolean = false,
    val uiSound: Boolean = true,
    val speed: PlaySpeed = PlaySpeed.NORMAL,
    val haptic: Boolean = true,
    val background: BackgroundSettings = BackgroundSettings(),
)

/** 自訂背景（S19）；[dim]、[blur] 是百分比 */
data class BackgroundSettings(val on: Boolean = false, val dim: Int = 60, val blur: Int = 20)

interface GameSettingsStore {
    fun load(): GameSettings
    fun save(settings: GameSettings)
}
