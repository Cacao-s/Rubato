package com.ruru.rubato.play

import com.ruru.rubato.settings.RefreshChoice

/** 一局遊玩用的正式設定（design S9）：打擊音效開關、接藍牙耳機時也響、更新率（D-65） */
data class PlayOptions(
    val hitSound: Boolean = true,
    val hitOnBluetooth: Boolean = false,
    val refresh: RefreshChoice = RefreshChoice.MAX,
)
