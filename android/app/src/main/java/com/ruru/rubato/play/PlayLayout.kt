package com.ruru.rubato.play

import com.ruru.rubato.core.geometry.Geometry
import kotlin.math.roundToInt

/**
 * 遊玩區在螢幕上的位置（D-66）：固定 16:9，置中、等比例放大，多出來的地方畫背景。
 * 遊玩區座標 x、y 是 0～1（D-13），換成螢幕像素就是 `left + x × width`、`top + y × height`。
 */
class PlayLayout(
    val surfaceWidth: Int,
    val surfaceHeight: Int,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
) {
    fun screenX(x: Double): Float = left + (x * width).toFloat()
    fun screenY(y: Double): Float = top + (y * height).toFloat()

    /** 高度比例的長度（點的半徑、長條寬，D-13 一律用高度的比例）換成像素 */
    fun size(value: Double): Float = (value * height).toFloat()

    fun playX(screenX: Float): Double = ((screenX - left) / width).toDouble()
    fun playY(screenY: Float): Double = ((screenY - top) / height).toDouble()

    /**
     * 背景圖等比例放大到蓋滿整個畫面、置中裁切（D-66、design-style〈背景的安全範圍〉）：
     * 回傳圖上要用的範圍 `[left, top, right, bottom]`（圖的像素）。16:9 的圖在 20:9 手機上下各裁 10%，在 16:10 平板左右各裁 5%。
     */
    fun backgroundCrop(imageWidth: Int, imageHeight: Int): IntArray {
        val scale = maxOf(surfaceWidth.toFloat() / imageWidth, surfaceHeight.toFloat() / imageHeight)
        val left = ((imageWidth - surfaceWidth / scale) / 2f).roundToInt()
        val top = ((imageHeight - surfaceHeight / scale) / 2f).roundToInt()
        return intArrayOf(left, top, imageWidth - left, imageHeight - top)
    }

    companion object {
        fun fit(surfaceWidth: Int, surfaceHeight: Int): PlayLayout {
            val w = surfaceWidth.toFloat()
            val h = surfaceHeight.toFloat()
            val aspect = Geometry.ASPECT.toFloat()
            return if (w / h > aspect) {
                val width = h * aspect
                PlayLayout(surfaceWidth, surfaceHeight, (w - width) / 2f, 0f, width, h)
            } else {
                val height = w / aspect
                PlayLayout(surfaceWidth, surfaceHeight, 0f, (h - height) / 2f, w, height)
            }
        }
    }
}
