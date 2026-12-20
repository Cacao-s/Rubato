package com.ruru.rubato.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.audio.OutputKind
import com.ruru.rubato.core.audio.likelyActiveOutput

/**
 * `AudioDeviceInfo.getType()` 對到校正值的裝置種類（data-model `calibration_v1`）：
 * 藍牙 A2DP、BLE 耳機、BLE 喇叭、助聽器都算藍牙。聽筒、電話線路這類不是放音樂的輸出，回 null。
 */
fun outputKindOf(type: Int): OutputKind? = when (type) {
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
    -> OutputKind.SPEAKER

    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_LINE_ANALOG,
    AudioDeviceInfo.TYPE_LINE_DIGITAL,
    AudioDeviceInfo.TYPE_AUX_LINE,
    -> OutputKind.WIRED

    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
    AudioDeviceInfo.TYPE_BLE_BROADCAST,
    AudioDeviceInfo.TYPE_HEARING_AID,
    -> OutputKind.BLUETOOTH

    AudioDeviceInfo.TYPE_USB_DEVICE,
    AudioDeviceInfo.TYPE_USB_ACCESSORY,
    AudioDeviceInfo.TYPE_USB_HEADSET,
    -> OutputKind.USB

    AudioDeviceInfo.TYPE_UNKNOWN,
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
    AudioDeviceInfo.TYPE_BUILTIN_MIC,
    AudioDeviceInfo.TYPE_TELEPHONY,
    AudioDeviceInfo.TYPE_FM,
    AudioDeviceInfo.TYPE_FM_TUNER,
    AudioDeviceInfo.TYPE_TV_TUNER,
    AudioDeviceInfo.TYPE_BUS,
    AudioDeviceInfo.TYPE_REMOTE_SUBMIX,
    -> null

    else -> OutputKind.OTHER
}

fun AudioDeviceInfo.toOutputDevice(): OutputDevice? =
    outputKindOf(type)?.let { OutputDevice(it, productName?.toString().orEmpty()) }

/** 找「現在聲音從哪裡出」：S14 顯示、延遲校正值的鍵（D-63）、換裝置自動暫停（D-37）。 */
class OutputDeviceTracker(context: Context) {
    private val audioManager = context.getSystemService(AudioManager::class.java)

    /**
     * Android 13 以上問系統「這類聲音會從哪裡出」；更舊的版本沒有這個 API，
     * 從所有輸出裝置照「藍牙 ＞ 有線 ＞ USB ＞ 喇叭」猜。
     */
    fun current(): OutputDevice? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val routed = try {
                audioManager.getAudioDevicesForAttributes(GameAudioAttributes.music)
                    .firstNotNullOfOrNull { it.toOutputDevice() }
            } catch (_: RuntimeException) {
                null
            }
            if (routed != null) return routed
        }
        return likelyActiveOutput(audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull { it.toOutputDevice() })
    }
}
