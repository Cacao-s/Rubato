package com.ruru.rubato.play

import com.ruru.rubato.settings.RefreshChoice

/**
 * 一局遊玩用的正式設定（design S9）：打擊音效開關、接藍牙耳機時也響、更新率（D-65）、
 * 延遲補償（有聲音用這個輸出裝置的校正值，沒有聲音用「只有觸控」的常數，M-27）。
 */
data class PlayOptions(
    val compensationMs: Int = 0,
    val hitSound: Boolean = true,
    val hitOnBluetooth: Boolean = false,
    val refresh: RefreshChoice = RefreshChoice.MAX,
)
