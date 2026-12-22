package com.ruru.rubato.core.calibration

import com.ruru.rubato.core.audio.OutputKind

/**
 * 沒校正過的輸出裝置用這類裝置的預設值（UQ-03、data-model `calibration_v1`），單位毫秒，不存檔。
 *
 * **全部「試玩原型再定」**，現在的數字只是出處裡的中間值：
 * - 喇叭：D-36 推算 20～45 ms，取 30。
 * - 藍牙：D-36 引用的 2019 實測 244～484 ms 取中間偏下，360（耳機差很多，所以才要校正）。
 * - 有線、USB、其他：沒有出處，先和喇叭一樣。
 */
object DefaultLatency {
    private const val SPEAKER_MS = 30
    private const val BLUETOOTH_MS = 360

    /** 找不到音樂、只有觸控時的補償（data-model M-27，原型定，先用 0） */
    const val TOUCH_ONLY_MS = 0

    fun forKind(kind: OutputKind): Int = when (kind) {
        OutputKind.BLUETOOTH -> BLUETOOTH_MS
        OutputKind.SPEAKER, OutputKind.WIRED, OutputKind.USB, OutputKind.OTHER -> SPEAKER_MS
    }
}
