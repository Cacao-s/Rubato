package com.ruru.rubato.core.audio

/**
 * 輸出裝置的種類，[code] 是延遲校正值存檔用的代碼（`calibration_v1` 的 `type`，D-63、data-model）。
 * [priority] 只在拿不到實際路由時用來猜「現在從哪裡出聲」：藍牙 ＞ 有線 ＞ USB ＞ 喇叭。
 */
enum class OutputKind(val code: String, val priority: Int) {
    BLUETOOTH("bluetooth", 4),
    WIRED("wired", 3),
    USB("usb", 2),
    SPEAKER("speaker", 1),
    OTHER("other", 0),
}

/** 一個輸出裝置；延遲校正值用「種類＋產品名稱」當鍵（D-63）。 */
data class OutputDevice(val kind: OutputKind, val name: String) {
    val calibrationKey: String get() = "${kind.code}:$name"
}

/** 拿不到實際路由時，從所有輸出裝置猜正在用的那個。 */
fun likelyActiveOutput(devices: Collection<OutputDevice>): OutputDevice? = devices.maxByOrNull { it.kind.priority }

/** 打擊音效這次要不要響：設定「打擊音效」關掉就不響；接藍牙時看「接藍牙耳機時也響」（F3、UQ-22）。 */
fun hitSoundAudible(enabled: Boolean, playOnBluetooth: Boolean, output: OutputKind?): Boolean =
    enabled && (output != OutputKind.BLUETOOTH || playOnBluetooth)
