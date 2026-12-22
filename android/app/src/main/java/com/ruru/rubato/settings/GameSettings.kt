package com.ruru.rubato.settings

import android.content.Context
import androidx.core.os.LocaleListCompat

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
)

interface GameSettingsStore {
    fun load(): GameSettings
    fun save(settings: GameSettings)
}

/**
 * 暫時用 SharedPreferences 存遊戲設定：資料庫（`settings` 表）還沒接進 App，接好之後換成資料庫的實作，
 * 欄位和預設值照 data-model。這個檔不在備份、搬家的範圍內。
 */
class PrefsGameSettingsStore(context: Context) : GameSettingsStore {
    private val prefs = context.applicationContext.getSharedPreferences("rubato_game_settings", Context.MODE_PRIVATE)

    override fun load(): GameSettings {
        val d = GameSettings()
        return GameSettings(
            language = AppLanguage.fromCode(prefs.getString("language", null)),
            themeId = prefs.getString("theme_id", null),
            hitSound = prefs.getBoolean("hit_sound", d.hitSound),
            hitSoundBluetooth = prefs.getBoolean("hit_sound_bluetooth", d.hitSoundBluetooth),
            uiSound = prefs.getBoolean("ui_sound", d.uiSound),
        )
    }

    override fun save(settings: GameSettings) {
        prefs.edit()
            .putString("language", settings.language.code)
            .putString("theme_id", settings.themeId)
            .putBoolean("hit_sound", settings.hitSound)
            .putBoolean("hit_sound_bluetooth", settings.hitSoundBluetooth)
            .putBoolean("ui_sound", settings.uiSound)
            .apply()
    }
}
