package com.ruru.rubato.core.touch

/** Rubato 同時最多算幾個點（design S11） */
const val MAX_TOUCH_POINTS = 10

/** 觸控測試（D-67、design S11）：手指全部離開前一直累積這一輪最多偵測到幾根 */
class TouchTestSession {
    var current: Int = 0
        private set

    /** 這一輪最多幾根；手指全離開、一輪結束後仍保留，直到 [reset] */
    var max: Int = 0
        private set

    /** 有手指在畫面上 */
    val active: Boolean get() = current > 0

    /** 一輪剛結束：量過、手指都離開了。「再測一次」「完成」這時才出現 */
    val finished: Boolean get() = max > 0 && current == 0

    fun onPointerCount(count: Int) {
        current = count.coerceAtLeast(0)
        if (current > max) max = current.coerceAtMost(MAX_TOUCH_POINTS)
    }

    fun reset() {
        current = 0
        max = 0
    }
}

/** 存起來的根數限制在 1～10；沒量到（0）回 null，不存 */
fun normalizedTouchMax(count: Int): Int? = count.takeIf { it >= 1 }?.coerceAtMost(MAX_TOUCH_POINTS)
