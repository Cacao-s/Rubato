package com.ruru.rubato.ui

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ruru.rubato.R
import com.ruru.rubato.audio.AudioInterruptionMonitor.Interruption
import com.ruru.rubato.audio.AudioInterruptionMonitor.Reason
import com.ruru.rubato.audio.OutputDeviceTracker
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.audio.OutputKind
import com.ruru.rubato.core.calibration.CalibrationEntry
import com.ruru.rubato.play.PlayPhase
import com.ruru.rubato.settings.DeviceStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayOutputSwitchTest {
    private val prefs = AppDriver.instrumentation.targetContext.getSharedPreferences(DeviceStore.FILE, Context.MODE_PRIVATE)
    private val buds = OutputDevice(OutputKind.BLUETOOTH, "Test Buds")
    private var calibrationBefore: String? = null

    @Before
    fun keepCalibration() {
        calibrationBefore = prefs.getString("calibration_v1", null)
    }

    @After
    fun restoreCalibration() {
        prefs.edit().putString("calibration_v1", calibrationBefore).commit()
    }

    /** 玩到一半換輸出裝置，繼續後還用舊裝置的延遲值：喇叭和藍牙差 0.2～0.4 秒，之後每一下都判成 Miss */
    @Test
    fun fb20261226c_switchingHeadphonesMidGameUsesTheirOwnLatency() = AppDriver.run {
        val play = onMain {
            vm.device.saveCalibration(buds, 210, CalibrationEntry.BY_TAP)
            vm.beginPlay(AppDriver.silentSong(), gameId = null, songUri = null, hasMusic = true)
            vm.play!!
        }
        waitUntil("開始玩") { play.phase == PlayPhase.Playing }
        onMain {
            play.onInterrupted(Interruption(Reason.OUTPUT_CHANGED, buds))
            play.resume()
        }
        assertEquals(PlayPhase.Playing, play.phase)
        assertEquals("繼續後扣的延遲（毫秒）是新裝置的", 210.0, play.game.compensationMs, 0.0)
    }

    @Test
    fun calibratingFromThePauseReturnsToTheSameGame() = AppDriver.run {
        prefs.edit().remove("calibration_v1").commit()
        val speaker = OutputDeviceTracker(AppDriver.instrumentation.targetContext).current()!!
        val play = onMain {
            vm.device.saveCalibration(buds, 210, CalibrationEntry.BY_TAP)
            vm.beginPlay(AppDriver.silentSong(), gameId = null, songUri = null, hasMusic = true)
            vm.play!!
        }
        waitUntil("開始玩") { play.phase == PlayPhase.Playing }
        onMain {
            play.onInterrupted(Interruption(Reason.OUTPUT_CHANGED, buds))
            play.resume()
            play.onInterrupted(Interruption(Reason.OUTPUT_CHANGED, speaker))
        }
        assertEquals(speaker, play.uncalibrated)
        click(R.string.s6_calibrate)
        waitUntil("校正畫面") { vm.screen == Screen.CALIBRATE }
        waitFor(R.string.calibration_title)
        onMain { vm.device.saveCalibration(speaker, 185, CalibrationEntry.BY_TAP) }
        AppDriver.instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        waitUntil("回到暫停") { vm.screen == Screen.PLAY }
        assertSame("還是同一局", play, vm.play)
        assertNull(play.uncalibrated)
        onMain { play.resume() }
        assertEquals(PlayPhase.Playing, play.phase)
        assertEquals(185.0, play.game.compensationMs, 0.0)
    }
}
