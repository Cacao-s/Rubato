package com.ruru.rubato.play

import android.graphics.Bitmap

/** 節奏點後面玩家自己的圖，蓋滿整個螢幕；[dim]（0～1）是主題的背景蓋上去多少 */
class PlayPicture(val image: Bitmap, val dim: Float) {
    companion object {
        /** 模糊 100% 時，佔畫面上看得到的圖寬多少 */
        const val MAX_BLUR = 0.03
    }
}
