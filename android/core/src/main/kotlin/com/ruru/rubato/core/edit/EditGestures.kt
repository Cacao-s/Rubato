package com.ruru.rubato.core.edit

import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.generator.BeatIndex
import com.ruru.rubato.core.generator.NotePlacement
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.directionAt
import com.ruru.rubato.core.geometry.passIndex
import com.ruru.rubato.core.geometry.passStartMs
import com.ruru.rubato.core.geometry.yAt
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/** 對齊拍子（D-49、design S8）：1/2 拍預設，可切 1/4、1/3、1 拍，或關 */
enum class SnapDivision(val division: Int) {
    OFF(0),
    WHOLE(1),
    HALF(2),
    THIRD(3),
    QUARTER(4),
    ;

    companion object {
        val DEFAULT = HALF
    }
}

/** 一趟一頁（UQ-21）的座標換算：判定線從一邊掃到另一邊的那一段，畫成和遊玩時一樣的遊玩區 */
class PassPage(val sweep: Sweep, val passIndex: Long) {
    val startMs: Long = sweep.passStartMs(passIndex)
    val endMs: Long = startMs + sweep.periodMs
    val direction: SweepDirection = sweep.directionAt(startMs + 1.0)

    fun contains(t: Long): Boolean = t >= startMs && t < endMs

    /**
     * S8 標籤上這一趟的時間（歌曲裡的實際時間，和 S3、S31 一致）：收進範圍 [[rangeStartMs], [rangeEndMs]]，
     * 第一趟從範圍開始、最後一趟到範圍結束，不會標出範圍外的時間。
     */
    fun labelSpan(rangeStartMs: Long, rangeEndMs: Long): Pair<Long, Long> {
        val from = maxOf(startMs, rangeStartMs)
        return from to maxOf(from, minOf(endMs, rangeEndMs))
    }

    /** 遊玩區高度 [y]（0～1）對到這一趟的哪個時間（超出上下界的收進這一趟） */
    fun timeAtY(y: Double): Long {
        val span = sweep.yBot - sweep.yTop
        val fraction = if (direction == SweepDirection.DOWN) (y - sweep.yTop) / span else (sweep.yBot - y) / span
        return startMs + (fraction.coerceIn(0.0, 1.0) * sweep.periodMs).roundToLong()
    }

    fun yAtTime(t: Long): Double = sweep.yAt(t)

    /** 往判定線前進的方向每毫秒走多少高度（有正負：往下是正的） */
    val ySpeedPerMs: Double
        get() = (sweep.yBot - sweep.yTop) / sweep.periodMs * (if (direction == SweepDirection.DOWN) 1.0 else -1.0)

    companion object {
        fun at(sweep: Sweep, timeMs: Long): PassPage = PassPage(sweep, sweep.passIndex(timeMs.toDouble()))

        /** 一趟和範圍重疊短過這個（一趟的 1/8）就加不了點，S8 不顯示、不能翻過去 */
        fun minOverlapMs(sweep: Sweep): Long = sweep.periodMs / 8

        /**
         * S8 看得到的趟（從第一趟算起）：和範圍 [[rangeStartMs], [rangeEndMs]) 重疊至少 [minOverlapMs]；
         * 範圍開頭或結尾只碰到一瞬間的那一趟不算。整段都不夠長時退回範圍開頭那一趟。
         */
        fun visibleRange(sweep: Sweep, rangeStartMs: Long, rangeEndMs: Long): LongRange {
            val min = minOverlapMs(sweep)
            var first = sweep.passIndex(rangeStartMs.toDouble())
            if (sweep.passStartMs(first) + sweep.periodMs - rangeStartMs < min) first++
            var last = sweep.passIndex((rangeEndMs - 1).toDouble())
            if (rangeEndMs - sweep.passStartMs(last) < min) last--
            return if (first <= last) first..last else sweep.passIndex(rangeStartMs.toDouble()).let { it..it }
        }
    }
}

/**
 * 把手勢變成節奏點（design S8〈增加模式：三種手勢〉）：時間吸到拍子格線，左右收進邊界、從暫停鍵推開，
 * 只組出點，不檢查規則（規則在 [ChartEditing.add]）。
 */
class GestureBuilder(private val chart: Chart, snap: SnapDivision = SnapDivision.DEFAULT) {
    var snap: SnapDivision = snap

    private val index: BeatIndex? = if (chart.timing.beats.size >= 2) BeatIndex(chart.timing.beats.toLongArray()) else null
    private val placement = NotePlacement(chart.sweep)

    /** 碰到左上角暫停鍵的點往右推開（預覽和加上去的位置一樣） */
    fun <T : Note> clearOfPause(note: T): T = placement.clearOfPause(note)

    /** 吸到格線；關閉或沒有拍點時原樣回傳 */
    fun snapTime(t: Long): Long {
        val index = index ?: return t
        return if (snap == SnapDivision.OFF) t else index.snap(t, snap.division)
    }

    /** 一拍（目前吸附單位的整拍）的長度，沒拍點時用判定線一趟的 1/4 */
    fun beatMs(t: Long): Long = index?.beatLengthAt(t.toDouble())?.roundToLong() ?: (chart.sweep.periodMs / 4)

    /** 目前吸附的一格有多長（毫秒），關閉時用 1/4 拍 */
    fun unitMs(t: Long): Long {
        val division = if (snap == SnapDivision.OFF) 4 else snap.division
        return maxOf(1L, beatMs(t) / division)
    }

    fun tap(t: Long, x: Double): TapNote = clearOfPause(ChartEditing.manualTap(snapTime(t), x))

    /**
     * 暫停時長按：頭在 [t]（已經是點到的位置換成的時間）、拖到 [dragEndT]（沒拖就是 null＝1 拍）。
     * 長度吸到格線，至少一格。
     */
    fun holdPaused(t: Long, x: Double, dragEndT: Long?): HoldNote {
        val head = snapTime(t)
        val duration = if (dragEndT == null) beatMs(head) else maxOf(unitMs(head), snapTime(dragEndT) - head)
        return clearOfPause(ChartEditing.manualHold(head, x, duration))
    }

    /**
     * 播放時長按：按下是頭、放開是尾，按多久長條就多長；不到 1/2 拍當點擊（回傳 [TapNote]）。
     */
    fun holdPlaying(pressT: Long, releaseT: Long, x: Double): Note {
        val head = snapTime(pressT)
        val duration = snapTime(releaseT) - head
        return clearOfPause(if (duration < beatMs(head) / 2) ChartEditing.manualTap(head, x) else ChartEditing.manualHold(head, x, duration))
    }

    /** [t] 之後的下一條格線（「一格▶」）；沒有拍點時往後一個 1/4 趟 */
    fun nextGrid(t: Long): Long = gridBetween(t, t + 2 * beatMs(t)).firstOrNull() ?: (t + chart.sweep.periodMs / 4)

    /** [t] 之前的上一條格線（「◀一格」） */
    fun prevGrid(t: Long): Long = gridBetween(t - 2 * beatMs(t) - 1, t - 1).lastOrNull() ?: (t - chart.sweep.periodMs / 4)

    /** 畫線的點：[start] 之後（不含）、到 [end]（含）之間經過的格線時間；沒有拍點時沒有格線 */
    fun gridBetween(startExclusive: Long, endInclusive: Long): List<Long> {
        val index = index ?: return emptyList()
        val division = if (snap == SnapDivision.OFF) SnapDivision.QUARTER.division else snap.division
        if (endInclusive <= startExclusive) return emptyList()
        val result = ArrayList<Long>()
        var k = floor(index.position(startExclusive.toDouble()) * division).toLong() + 1
        while (true) {
            val t = index.timeAt(k.toDouble() / division).roundToLong()
            if (t > endInclusive) break
            if (t > startExclusive) result += t
            k++
        }
        return result
    }
}

/**
 * 記錄一條畫線（design S8：路徑每經過一條格線就放一個點，左右照手指的位置；往反方向拖的那段不算）。
 * 暫停時手指的高度換成時間餵進來；播放時手指跟著判定線走，餵的是目前的歌曲時間。
 */
class LineRecorder(private val builder: GestureBuilder, startT: Long, startX: Double) {
    private val headT = builder.snapTime(startT)
    private val headX = ChartEditing.clampX(startX)
    private val points = ArrayList<LinePoint>()
    private var farthestT = startT
    private var lastRawT = startT
    private var lastRawX = startX
    private var lastGridT = headT

    val head: Pair<Long, Double> get() = headT to headX

    /** 手指現在在時間 [t]、左右 [x]；經過的格線各記一個點 */
    fun update(t: Long, x: Double) {
        if (t <= farthestT) return
        for (grid in builder.gridBetween(lastGridT, t)) {
            val f = if (t == lastRawT) 1.0 else ((grid - lastRawT).toDouble() / (t - lastRawT)).coerceIn(0.0, 1.0)
            val gx = lastRawX + (x - lastRawX) * f
            points += LinePoint(grid, ChartEditing.clampX(gx))
            lastGridT = grid
        }
        farthestT = t
        lastRawT = t
        lastRawX = x
    }

    /** 目前記到的樣子，給畫面畫預覽；只有線頭時是 null */
    fun preview(): LineNote? = if (points.isEmpty()) null else builder.clearOfPause(ChartEditing.manualLine(headT, headX, points.toList()))

    /** 放開手指：至少 2 個點（線頭加一個）才是畫線，只有線頭就當點擊 */
    fun finish(): Note = preview() ?: builder.clearOfPause(ChartEditing.manualTap(headT, headX))
}

/**
 * 減少模式、手指點到哪個點（design S8）：點擊、長按的頭、長條，畫線上任何地方（線頭、點、連線）。
 * [hitRadius] 是按的範圍（高度單位，至少 48 dp 換算過來）；座標是遊玩區 0～1。
 * 只看開始時間在這一趟 [page] 裡的點；同時點到好幾個時取最近的，頭比身體優先。
 */
object NoteHitTest {
    fun find(notes: List<Note>, page: PassPage, x: Double, y: Double, hitRadius: Double): Note? {
        var best: Note? = null
        var bestScore = Double.MAX_VALUE
        for (note in notes) {
            if (!page.contains(note.t)) continue
            val score = score(note, page, x, y, hitRadius) ?: continue
            if (score < bestScore) {
                best = note
                bestScore = score
            }
        }
        return best
    }

    /** 越小越近；沒點到回傳 null。身體（長條、連線）加一個懲罰，頭優先 */
    private fun score(note: Note, page: PassPage, x: Double, y: Double, hitRadius: Double): Double? {
        val sweep = page.sweep
        val head = Geometry.distance(note.x, sweep.yAt(note.t), x, y)
        var best = if (head <= hitRadius) head else Double.MAX_VALUE
        when (note) {
            is TapNote -> Unit
            is HoldNote -> {
                val y0 = sweep.yAt(note.t)
                val tail = (y0 + (if (page.direction == SweepDirection.DOWN) 1.0 else -1.0) * note.durationMs * abs(page.ySpeedPerMs)).coerceIn(0.0, 1.0)
                val d = segmentDistance(note.x * Geometry.ASPECT, y0, note.x * Geometry.ASPECT, tail, x * Geometry.ASPECT, y)
                if (d <= maxOf(Geometry.HOLD_WIDTH / 2, hitRadius * 0.6)) best = minOf(best, d + BODY_PENALTY)
            }
            is LineNote -> {
                var px = note.x
                var py = sweep.yAt(note.t)
                for (point in note.points) {
                    val qx = point.x
                    val qy = sweep.yAt(point.t)
                    val dot = Geometry.distance(qx, qy, x, y)
                    if (dot <= hitRadius) best = minOf(best, dot + BODY_PENALTY / 2)
                    val d = segmentDistance(px * Geometry.ASPECT, py, qx * Geometry.ASPECT, qy, x * Geometry.ASPECT, y)
                    if (d <= maxOf(Geometry.LINE_WIDTH / 2, hitRadius * 0.6)) best = minOf(best, d + BODY_PENALTY)
                    px = qx
                    py = qy
                }
            }
        }
        return if (best == Double.MAX_VALUE) null else best
    }

    private const val BODY_PENALTY = 0.001

    private fun segmentDistance(x1: Double, y1: Double, x2: Double, y2: Double, px: Double, py: Double): Double {
        val dx = x2 - x1
        val dy = y2 - y1
        val lengthSquared = dx * dx + dy * dy
        val u = if (lengthSquared == 0.0) 0.0 else (((px - x1) * dx + (py - y1) * dy) / lengthSquared).coerceIn(0.0, 1.0)
        val cx = x1 + u * dx - px
        val cy = y1 + u * dy - py
        return Math.sqrt(cx * cx + cy * cy)
    }
}
