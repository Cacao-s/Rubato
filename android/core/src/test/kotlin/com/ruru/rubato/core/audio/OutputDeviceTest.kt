package com.ruru.rubato.core.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputDeviceTest {
    @Test
    fun codesMatchCalibrationStore() {
        assertEquals(
            listOf("bluetooth", "wired", "usb", "speaker", "other"),
            OutputKind.entries.map { it.code },
        )
        assertEquals("bluetooth:Buds X", OutputDevice(OutputKind.BLUETOOTH, "Buds X").calibrationKey)
    }

    @Test
    fun guessesHeadphonesOverSpeaker() {
        val speaker = OutputDevice(OutputKind.SPEAKER, "Pixel")
        val wired = OutputDevice(OutputKind.WIRED, "Headset")
        val buds = OutputDevice(OutputKind.BLUETOOTH, "Buds X")
        assertEquals(speaker, likelyActiveOutput(listOf(speaker)))
        assertEquals(wired, likelyActiveOutput(listOf(speaker, wired)))
        assertEquals(buds, likelyActiveOutput(listOf(wired, speaker, buds)))
        assertNull(likelyActiveOutput(emptyList()))
    }

    /** 設定的「打擊音效」「接藍牙耳機時也響」（F3、UQ-22） */
    @Test
    fun hitSoundSwitches() {
        assertTrue(hitSoundAudible(enabled = true, playOnBluetooth = false, output = OutputKind.SPEAKER))
        assertTrue(hitSoundAudible(enabled = true, playOnBluetooth = false, output = null))
        assertFalse(hitSoundAudible(enabled = true, playOnBluetooth = false, output = OutputKind.BLUETOOTH))
        assertTrue(hitSoundAudible(enabled = true, playOnBluetooth = true, output = OutputKind.BLUETOOTH))
        assertFalse(hitSoundAudible(enabled = false, playOnBluetooth = true, output = OutputKind.SPEAKER))
        assertFalse(hitSoundAudible(enabled = false, playOnBluetooth = true, output = OutputKind.BLUETOOTH))
    }
}
