package com.ruru.rubato.db

import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.settings.AppLanguage
import com.ruru.rubato.settings.BackgroundSettings
import com.ruru.rubato.settings.GameSettings
import com.ruru.rubato.settings.GameSettingsStore

/** 跟著備份的遊戲設定：固定一列的 `settings` 表（M-18）。只有這幾欄在資料庫，這台手機的偏好在 `rubato_device`（M-19） */
class DbGameSettingsStore(private val db: RubatoDatabase) : GameSettingsStore {
    override fun load(): GameSettings {
        val row = db.settingsQueries.settingsRow().executeAsOneOrNull() ?: return GameSettings()
        return GameSettings(
            language = AppLanguage.fromCode(row.language),
            themeId = row.theme_id,
            hitSound = row.hit_sound != 0L,
            hitSoundBluetooth = row.hit_sound_bluetooth != 0L,
            uiSound = row.ui_sound != 0L,
            speed = PlaySpeed.of(row.speed) ?: PlaySpeed.NORMAL,
            haptic = row.haptic != 0L,
            background = BackgroundSettings(row.background_on != 0L, row.background_dim.toInt(), row.background_blur.toInt()),
        )
    }

    override fun save(settings: GameSettings) {
        db.settingsQueries.updateSettings(
            language = settings.language.code,
            themeId = settings.themeId,
            hitSound = if (settings.hitSound) 1L else 0L,
            hitSoundBluetooth = if (settings.hitSoundBluetooth) 1L else 0L,
            uiSound = if (settings.uiSound) 1L else 0L,
            speed = settings.speed.percent.toLong(),
            haptic = if (settings.haptic) 1L else 0L,
            backgroundOn = if (settings.background.on) 1L else 0L,
            backgroundDim = settings.background.dim.toLong(),
            backgroundBlur = settings.background.blur.toLong(),
        )
    }
}
