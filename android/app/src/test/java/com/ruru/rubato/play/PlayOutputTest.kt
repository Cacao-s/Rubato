package com.ruru.rubato.play

import com.ruru.rubato.R
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.audio.OutputKind
import com.ruru.rubato.play.OutputLatency.Basis
import com.ruru.rubato.settings.outputName
import com.ruru.rubato.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayOutputTest {
    private val speaker = OutputDevice(OutputKind.SPEAKER, "Pixel")
    private val buds = OutputDevice(OutputKind.BLUETOOTH, "Buds X")
    private val measured = HashMap(mapOf(speaker to 40))
    private val output = PlayOutput(speaker) { device ->
        val offset = measured[device]
        if (offset != null) OutputLatency(offset, Basis.MEASURED) else OutputLatency(200, Basis.PRESET)
    }

    /** 拿剛拔掉的耳機的延遲值判定，每一下都會變成 Miss */
    @Test
    fun aCalibratedOutputBringsItsOwnLatency() {
        measured[buds] = 210
        assertTrue(output.switchTo(buds))
        assertEquals(210, output.latency.offsetMs)
        assertNull(output.uncalibrated)
        assertEquals(UiText(R.string.s6_reason_output_calibrated, outputName(buds)), output.changedReason)
    }

    @Test
    fun anUncalibratedOutputIsAskedAboutUntilTheGameGoesOn() {
        output.switchTo(buds)
        assertEquals(buds, output.uncalibrated)
        assertEquals(200, output.latency.offsetMs)
        assertNull("改成顯示「還沒校正」那一行，不再多寫一次換了裝置", output.changedReason)
        output.played()
        assertNull(output.uncalibrated)
        assertFalse(output.switchTo(buds))
        assertNull("同一個裝置玩過就不再問", output.uncalibrated)
    }

    @Test
    fun calibratingDuringThePauseChangesTheLatencyAndTheReason() {
        output.switchTo(buds)
        output.refresh()
        assertEquals("沒校正就回來，還是要提醒", buds, output.uncalibrated)
        measured[buds] = 185
        output.refresh()
        assertNull(output.uncalibrated)
        assertEquals(185, output.latency.offsetMs)
        assertEquals(UiText(R.string.s6_reason_output_calibrated, outputName(buds)), output.calibratedReason)
    }

    @Test
    fun goingBackToTheFirstOutputAsksNothing() {
        output.switchTo(buds)
        assertTrue(output.switchTo(speaker))
        assertNull(output.uncalibrated)
        assertEquals(40, output.latency.offsetMs)
    }

    /** 找不到音樂時用固定的觸控補償，換什麼耳機都不用校正 */
    @Test
    fun aSilentGameNeverAsksToCalibrate() {
        val silent = PlayOutput(speaker) { OutputLatency(20, Basis.TOUCH_ONLY) }
        silent.switchTo(buds)
        assertNull(silent.uncalibrated)
        assertEquals(20, silent.latency.offsetMs)
        assertEquals(UiText(R.string.s6_reason_output_changed, outputName(buds)), silent.changedReason)
    }
}
