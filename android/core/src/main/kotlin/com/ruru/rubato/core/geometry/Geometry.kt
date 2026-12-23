package com.ruru.rubato.core.geometry

import kotlin.math.sqrt

/**
 * 共用幾何常數（D-13、design〈共用：遊玩區〉）：自動產生、修改關卡、遊玩三邊用同一組，版本寫進譜面的 `geo`。
 * 座標：x 是遊玩區寬度的 0～1、y 是高度的 0～1（0 在上）；大小一律用高度的比例。
 * 標「原型」的數字要試玩原型再定；改了任何一個要把 [VERSION] 加一（data-model〈Migration 與版本〉）。
 */
object Geometry {
    const val VERSION = 1

    /** 遊玩區長寬比 16:9（D-66） */
    const val ASPECT = 16.0 / 9.0

    /** 上方資訊帶 y 0～0.12、下方資訊帶 y 0.88～1 */
    const val TOP_BAND = 0.12
    const val BOTTOM_BAND = 0.88

    /** 點擊半徑 r（高度單位） */
    const val NOTE_RADIUS = 0.06

    /**
     * 判定線離上下邊緣多遠（高度的比例）：節奏點不能碰到系統手勢區（使用者 2026-12-22）。
     * 手勢區在 Pixel 4 橫拿時是高度的 8.1%（32 dp），矮一點的手機（360 dp）是 8.9%；點的半徑 6%，中心要離邊 14.9% 以上。
     * 使用者還在 12%、15% 之間定，改這一個值就好。
     */
    const val SWEEP_EDGE = 0.15

    /** 判定線來回的範圍（新譜面的預設 `yTop`、`yBot`）；已經建好的譜面用自己存的，不跟著改 */
    const val Y_TOP = SWEEP_EDGE
    const val Y_BOT = 1.0 - SWEEP_EDGE

    /** 左右範圍：r ÷ 16/9 ＋ 0.02 的安全邊距 */
    const val EDGE_MARGIN = 0.02
    const val X_MIN = 0.054
    const val X_MAX = 0.946

    const val HOLD_WIDTH = 0.07
    const val LINE_WIDTH = 0.025
    const val LINE_DOT_RADIUS = NOTE_RADIUS * 0.5

    /** 點擊之間可以疊一點：圓心距離 ≥ 2r × (1 − ε) */
    const val TAP_OVERLAP_EPSILON = 0.25

    /**
     * 畫線每一段和水平線的夾角下限（度）：使用者 2026-12-22 定「畫線不能是橫的」。
     * 30° 是 AI 定的初值，試玩原型再調。
     */
    const val LINE_MIN_ANGLE_DEG = 30.0

    /** 按的範圍比畫出來的大：1.3 r（原型） */
    const val HIT_RADIUS_FACTOR = 1.3
    const val HIT_RADIUS = NOTE_RADIUS * HIT_RADIUS_FACTOR

    /**
     * 暫停鍵的範圍：遊玩區左上角 x 0～[PAUSE_RIGHT]、y 0～[PAUSE_BOTTOM]，節奏點不能蓋住（使用者 2026-12-22）。
     * S5 的暫停鍵是離遊玩區左上 8 dp、6 dp 的 48 dp 方塊，右下角在 56 dp、54 dp；
     * 遊玩區最矮 360 dp（寬 640 dp）時換算成 x 0.0875、y 0.15，取 0.09、0.15。比這更矮的螢幕，S5 把暫停鍵縮進這個範圍。
     */
    const val PAUSE_RIGHT = 0.09
    const val PAUSE_BOTTOM = 0.15

    /** 節奏點離暫停鍵要多遠：要按的圓連同按的範圍（[HIT_RADIUS]）都不碰到 */
    const val PAUSE_CLEARANCE = HIT_RADIUS

    /** 節奏點提前多久出現：上架版定案一趟（使用者 2026-12-23；design〈T_pre 的建議〉）；debug 版試玩設定可改 */
    val DEFAULT_T_PRE = TPre.ONE_PASS

    /** 兩點在遊玩區的距離，換成高度單位：√((Δx × 16/9)² ＋ Δy²) */
    fun distance(x1: Double, y1: Double, x2: Double, y2: Double): Double {
        val dx = (x1 - x2) * ASPECT
        val dy = y1 - y2
        return sqrt(dx * dx + dy * dy)
    }

    /** 圓心在 ([x], [y])、半徑 [radius]（高度單位）的圓有沒有碰到暫停鍵的範圍；剛好貼著不算 */
    fun touchesPause(x: Double, y: Double, radius: Double = PAUSE_CLEARANCE): Boolean {
        val dx = maxOf(0.0, (x - PAUSE_RIGHT) * ASPECT)
        val dy = maxOf(0.0, y - PAUSE_BOTTOM)
        return dx * dx + dy * dy < radius * radius - 1e-12
    }

    /** 高度 [y]、半徑 [radius] 的圓不碰到暫停鍵，x 至少要多少；這個高度碰不到時回傳 0 */
    fun pauseClearX(y: Double, radius: Double = PAUSE_CLEARANCE): Double {
        val dy = maxOf(0.0, y - PAUSE_BOTTOM)
        if (dy >= radius) return 0.0
        return PAUSE_RIGHT + sqrt(radius * radius - dy * dy) / ASPECT
    }
}

/** T_pre：節奏點在判定時間前幾趟出現（design：一趟、一趟半、兩趟，原型做成開關） */
enum class TPre(val passes: Double) {
    ONE_PASS(1.0),
    ONE_AND_HALF_PASSES(1.5),
    TWO_PASSES(2.0),
}
