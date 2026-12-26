package com.ruru.rubato.settings

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ruru.rubato.audio.OutputDeviceTracker
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.calibration.CalibrationEntry
import com.ruru.rubato.core.calibration.CalibrationTable
import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.db.DbGameSettingsStore
import com.ruru.rubato.db.RubatoDb
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.play.HitVibration
import com.ruru.rubato.play.LiveVibration
import com.ruru.rubato.ui.UiSound

/**
 * S9～S11 共用的設定狀態：讀寫「跟著備份」的遊戲設定（[GameSettingsStore]）和「這台手機」的偏好設定（[DeviceStore]）。
 * 畫面直接讀這裡的 state；改設定一律走這裡的函式，存檔和套用（語言）一次做完。
 */
class SettingsState(
    context: Context,
    private val games: GameSettingsStore = DbGameSettingsStore(RubatoDb.get(context)),
    private val device: DeviceStore = DeviceStore(context),
    private val vibration: HitVibration? = LiveVibration.ifSupported(context),
    private val onSpeedChanged: () -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val outputs = OutputDeviceTracker(appContext)

    var game: GameSettings by mutableStateOf(loadGame())
        private set

    var calibration: CalibrationTable by mutableStateOf(device.calibration())
        private set

    var touchMax: Int? by mutableStateOf(device.touchMaxFingers)
        private set

    var refresh: RefreshChoice by mutableStateOf(device.refreshChoice)
        private set

    /** 目前聲音從哪裡出；進畫面時問一次，從校正畫面回來再問一次（[refreshOutput]） */
    var output: OutputDevice? by mutableStateOf(outputs.current())
        private set

    /** 手機最高更新率（Hz）；只有 60Hz 或更低時 S9 不顯示更新率那一項（design S9） */
    val maxRefreshRate: Float = appContext.getSystemService(DisplayManager::class.java)
        .getDisplay(Display.DEFAULT_DISPLAY)?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 60f

    val showsRefreshChoice: Boolean get() = maxRefreshRate > 60.5f

    val theme: ThemeOption get() = AppThemes.byId(game.themeId)

    private fun loadGame() = games.load().copy(language = AppLanguage.fromLocales(AppCompatDelegate.getApplicationLocales()))

    fun reload() {
        game = loadGame()
    }

    fun refreshOutput() {
        output = outputs.current()
        calibration = device.calibration()
    }

    fun setLanguage(language: AppLanguage) {
        if (language == game.language) return
        update(game.copy(language = language))
        AppCompatDelegate.setApplicationLocales(language.toLocales())
    }

    fun setTheme(id: String) {
        update(game.copy(themeId = id))
        AppTheme.select(id)
    }

    fun setHitSound(on: Boolean) = update(game.copy(hitSound = on))

    fun setHitSoundBluetooth(on: Boolean) = update(game.copy(hitSoundBluetooth = on))

    val canVibrate: Boolean get() = vibration != null

    fun setHaptic(on: Boolean) {
        update(game.copy(haptic = on))
        if (on) vibration?.hit(soft = false)
    }

    fun setUiSound(on: Boolean) {
        update(game.copy(uiSound = on))
        UiSound.enabled = on
        if (on) UiSound.result()
    }

    /** 沒有自己選速度的遊戲都用這個 */
    fun setSpeed(speed: PlaySpeed) {
        update(game.copy(speed = speed))
        onSpeedChanged()
    }

    fun setBackground(background: BackgroundSettings) = update(game.copy(background = background))

    fun chooseRefresh(choice: RefreshChoice) {
        device.refreshChoice = choice
        refresh = choice
    }

    fun saveCalibration(target: OutputDevice, offsetMs: Int, by: String) {
        calibration = device.saveCalibration(target, offsetMs, by)
    }

    fun calibrationEntry(target: OutputDevice): CalibrationEntry? = calibration.entryFor(target)

    fun saveTouchMax(count: Int) {
        device.saveTouchMax(count)?.let { touchMax = device.touchMaxFingers }
    }

    fun markTutorialSeen() {
        device.tutorialSeen = true
    }

    private fun update(value: GameSettings) {
        game = value
        games.save(value)
    }
}
