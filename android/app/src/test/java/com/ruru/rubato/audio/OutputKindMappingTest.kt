package com.ruru.rubato.audio

import android.media.AudioDeviceInfo
import com.ruru.rubato.core.audio.OutputKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 裝置種類對到校正值的 `type`（data-model `calibration_v1`）。 */
class OutputKindMappingTest {
    @Test
    fun speakers() {
        assertEquals(OutputKind.SPEAKER, outputKindOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
        assertEquals(OutputKind.SPEAKER, outputKindOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE))
    }

    @Test
    fun wired() {
        assertEquals(OutputKind.WIRED, outputKindOf(AudioDeviceInfo.TYPE_WIRED_HEADSET))
        assertEquals(OutputKind.WIRED, outputKindOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES))
        assertEquals(OutputKind.WIRED, outputKindOf(AudioDeviceInfo.TYPE_LINE_ANALOG))
    }

    /** 藍牙 A2DP、BLE 耳機、BLE 喇叭、助聽器都算藍牙 */
    @Test
    fun bluetoothFamily() {
        for (type in listOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST,
            AudioDeviceInfo.TYPE_HEARING_AID,
        )) {
            assertEquals("type $type", OutputKind.BLUETOOTH, outputKindOf(type))
        }
    }

    @Test
    fun usb() {
        assertEquals(OutputKind.USB, outputKindOf(AudioDeviceInfo.TYPE_USB_HEADSET))
        assertEquals(OutputKind.USB, outputKindOf(AudioDeviceInfo.TYPE_USB_DEVICE))
    }

    @Test
    fun notMusicOutputs() {
        assertNull(outputKindOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE))
        assertNull(outputKindOf(AudioDeviceInfo.TYPE_TELEPHONY))
        assertNull(outputKindOf(AudioDeviceInfo.TYPE_REMOTE_SUBMIX))
    }

    @Test
    fun othersAndUnknownFutureTypes() {
        assertEquals(OutputKind.OTHER, outputKindOf(AudioDeviceInfo.TYPE_HDMI))
        assertEquals(OutputKind.OTHER, outputKindOf(999))
    }
}
