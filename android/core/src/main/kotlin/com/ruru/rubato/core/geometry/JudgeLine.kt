package com.ruru.rubato.core.geometry

import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/** 判定線（D-47、data-model〈判定線位置〉）：在 `yTop`、`yBot` 之間來回的三角波，一趟走整數拍 */
object JudgeLine {
    /** 挑一趟幾拍時的目標秒數（原型） */
    const val TARGET_PERIOD_MS = 2_000.0

    /** 一趟可以走的拍數（D-47） */
    val BEAT_CHOICES: List<Int> = listOf(2, 4, 8)

    /** 一趟的毫秒數：拍長 × 一趟幾拍，四捨五入成整數毫秒 */
    fun periodMs(bpm: Double, beatsPerPass: Int): Long {
        require(bpm > 0) { "bpm must be > 0: $bpm" }
        require(beatsPerPass > 0) { "beatsPerPass must be > 0: $beatsPerPass" }
        return (60_000.0 * beatsPerPass / bpm).roundToLong()
    }

    /** D-47：在 2、4、8 拍裡挑秒數最接近目標的；一樣近時取拍數少的 */
    fun chooseBeatsPerPass(
        bpm: Double,
        targetMs: Double = TARGET_PERIOD_MS,
        choices: List<Int> = BEAT_CHOICES,
    ): Int {
        require(bpm > 0) { "bpm must be > 0: $bpm" }
        // |k × 60000 ÷ bpm − target| 同乘 bpm，比整數部分，避免浮點誤差讓平手的結果不固定
        return choices.minBy { abs(it * 60_000.0 - targetMs * bpm) }
    }

    /** 給 BPM 和一趟幾拍，組出譜面的 `sweep` */
    fun sweepFor(
        bpm: Double,
        beatsPerPass: Int,
        originMs: Long,
        yTop: Double = Geometry.Y_TOP,
        yBot: Double = Geometry.Y_BOT,
        firstDir: SweepDirection = SweepDirection.DOWN,
    ): Sweep = Sweep(periodMs(bpm, beatsPerPass), originMs, yTop, yBot, firstDir)
}

/** 第幾趟：起點那一趟是 0，起點之前是負的 */
fun Sweep.passIndex(timeMs: Double): Long = floor((timeMs - originMs) / passMs).toLong()

/** 第 [passIndex] 趟開始（也就是轉折點）的時間 */
fun Sweep.passStartMs(passIndex: Long): Long = originMs + (passIndex * passMs).roundToLong()

/** 這個時間判定線往哪走：偶數趟是 `firstDir`，奇數趟反方向 */
fun Sweep.directionAt(timeMs: Double): SweepDirection =
    if (Math.floorMod(passIndex(timeMs), 2L) == 0L) firstDir else firstDir.opposite

/** 判定線在這個時間的高度（遊玩區高度的 0～1） */
fun Sweep.yAt(timeMs: Double): Double {
    val phase = (timeMs - originMs) / passMs
    val fraction = phase - floor(phase)
    val span = yBot - yTop
    return if (directionAt(timeMs) == SweepDirection.DOWN) yTop + fraction * span else yBot - fraction * span
}

fun Sweep.yAt(timeMs: Long): Double = yAt(timeMs.toDouble())

/** 節奏點（線頭、長按頭）的高度：判定線在它的時間掃到哪裡 */
fun Note.headY(sweep: Sweep): Double = sweep.yAt(t)

/** 畫線上一個點的高度 */
fun LinePoint.y(sweep: Sweep): Double = sweep.yAt(t)

/** 節奏點開始出現的時間：判定時間往前 T_pre 趟（畫線、長按整條一起出現） */
fun Note.appearMs(sweep: Sweep, tPre: TPre = Geometry.DEFAULT_T_PRE): Double = t - tPre.passes * sweep.passMs

/** 進度環：出現時 0，到判定時間剛好 1（design〈節奏點從出現到消失〉） */
fun Note.approachProgress(sweep: Sweep, nowMs: Double, tPre: TPre = Geometry.DEFAULT_T_PRE): Double {
    val appear = appearMs(sweep, tPre)
    return ((nowMs - appear) / (t - appear)).coerceIn(0.0, 1.0)
}

/** 判定線已經在這個點的那一趟（「輪到了」，畫成不透明）；還沒折回來就是 false（半透明） */
fun Note.isInCurrentPass(sweep: Sweep, nowMs: Double): Boolean = sweep.passIndex(nowMs) == sweep.passIndex(t.toDouble())

/** A place in the play area, both 0 to 1. */
data class PlayPoint(val x: Double, val y: Double)

private const val MAX_CORNERS = 64L

/** The way of the finger to each judged point: straight, with a corner where the judgement line turns. */
fun LineNote.legs(sweep: Sweep): List<List<PlayPoint>> {
    var from = LinePoint(t, x)
    return points.map { to ->
        val leg = arrayListOf(PlayPoint(from.x, sweep.yAt(from.t)))
        val first = sweep.passIndex(from.t.toDouble()) + 1
        val last = sweep.passIndex(to.t.toDouble())
        if (last - first < MAX_CORNERS) {
            for (pass in first..last) {
                val turn = sweep.originMs + pass * sweep.passMs
                if (turn <= from.t || turn >= to.t) continue
                val share = (turn - from.t) / (to.t - from.t)
                val down = (Math.floorMod(pass, 2L) == 0L) == (sweep.firstDir == SweepDirection.DOWN)
                leg += PlayPoint(from.x + (to.x - from.x) * share, if (down) sweep.yTop else sweep.yBot)
            }
        }
        leg += PlayPoint(to.x, sweep.yAt(to.t))
        from = to
        leg
    }
}
