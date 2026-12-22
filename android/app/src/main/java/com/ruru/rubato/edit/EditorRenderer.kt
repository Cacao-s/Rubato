package com.ruru.rubato.edit

import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.ruru.rubato.R
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.chart.Timing
import com.ruru.rubato.core.edit.SnapDivision
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.directionAt
import com.ruru.rubato.core.geometry.yAt
import com.ruru.rubato.play.PlayLayout
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.play.SnowArt
import com.ruru.rubato.play.ThemeArt
import java.util.Locale

/**
 * S8 遊玩區的繪製（design〈共用：遊玩區〉〈版面〉）：和遊玩時一樣的 16:9 遊玩區、一樣的幾何和配色，
 * 畫的是「一趟一頁」——判定線就是播放位置，拍子格線是橫線，下一趟的點畫淡色只能看。
 * 遊玩的 `PlayRenderer` 不動；這裡共用 [PlayLayout]、[AppTheme]、[Geometry]，節奏點的樣子照它畫。
 */
class EditorRenderer(private val resources: Resources) {
    private val theme = AppTheme
    private val snow = AppTheme.colors.art == ThemeArt.FIRST_SNOW
    private val art = SnowArt()
    private val bg = Paint()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT }
    private val path = Path()
    private val arc = RectF()
    private var configured: PlayLayout? = null
    private var beatLabels: BeatLabels? = null
    private var labelsFor: Timing? = null

    fun draw(canvas: Canvas, layout: PlayLayout, c: EditorController) {
        if (configured !== layout) {
            configured = layout
            bg.shader = LinearGradient(0f, 0f, 0f, layout.surfaceHeight.toFloat(), theme.BG_TOP, theme.BG_BOTTOM, Shader.TileMode.CLAMP)
        }
        if (snow) art.drawBackground(canvas, layout, null) else canvas.drawRect(0f, 0f, layout.surfaceWidth.toFloat(), layout.surfaceHeight.toFloat(), bg)
        val state = c.state
        val sweep = state.chart.sweep
        val page = c.page
        val timing = state.chart.timing
        if (labelsFor !== timing) {
            labelsFor = timing
            beatLabels = BeatLabels(timing, resources)
        }

        drawSafeArea(canvas, layout, sweep)
        drawGrid(canvas, layout, sweep, timing, page.startMs, page.endMs, c.snap)

        val nextEnd = page.endMs + sweep.periodMs
        val here = ArrayList<Note>()
        val next = ArrayList<Note>()
        for (note in state.playable) {
            when {
                note.t >= page.startMs && note.t < page.endMs -> here += note
                note.t >= page.endMs && note.t < nextEnd -> next += note
            }
        }
        for (note in next) drawBody(canvas, layout, sweep, note, NEXT_ALPHA, null)
        for (note in next) drawHead(canvas, layout, sweep, note, NEXT_ALPHA, null)
        for (note in here) drawBody(canvas, layout, sweep, note, 1f, null)
        for (note in here.asReversed()) drawHead(canvas, layout, sweep, note, 1f, null)

        drawJudgeLine(canvas, layout, sweep, c.timeMs)
        c.reject?.let { drawReject(canvas, layout, sweep, it, page.startMs, page.endMs) }
        c.gesturePreview?.let {
            drawBody(canvas, layout, sweep, it, 0.75f, theme.HUD)
            drawHead(canvas, layout, sweep, it, 0.75f, theme.HUD)
        }
        drawHeader(canvas, layout, sweep, c)
        c.notice?.let { drawNotice(canvas, layout, it.resolve(resources)) }
    }

    /**
     * 放點的範圍：判定線範圍外調深、不畫上下邊界線（和 S5 一樣，使用者 2026-12-22）；左右邊界畫虛線；
     * 左上角淡淡畫出暫停鍵，那一塊放的點會被推開（[com.ruru.rubato.core.generator.NotePlacement.clearOfPause]）。
     */
    private fun drawSafeArea(canvas: Canvas, layout: PlayLayout, sweep: Sweep) {
        val w = layout.surfaceWidth.toFloat()
        val t = layout.screenY(sweep.yTop)
        val b = layout.screenY(sweep.yBot)
        fill.color = theme.OUTSIDE_SWEEP
        canvas.drawRect(0f, 0f, w, t, fill)
        canvas.drawRect(0f, b, w, layout.surfaceHeight.toFloat(), fill)
        stroke.strokeWidth = layout.size(0.003)
        stroke.color = withAlpha(theme.SUBTLE, 0.35f)
        stroke.pathEffect = DashPathEffect(floatArrayOf(layout.size(0.02), layout.size(0.015)), 0f)
        for (x in doubleArrayOf(Geometry.X_MIN, Geometry.X_MAX)) canvas.drawLine(layout.screenX(x), t, layout.screenX(x), b, stroke)
        stroke.pathEffect = null
        drawPauseMark(canvas, layout)
    }

    /** S5 暫停鍵的記號，畫在暫停鍵範圍的中間；兩條的大小是 S5 的 5 dp × 18 dp 在 Pixel 4（遊玩區高 393 dp）上的比例。只是提示，按了沒作用 */
    private fun drawPauseMark(canvas: Canvas, layout: PlayLayout) {
        val cx = layout.screenX(Geometry.PAUSE_RIGHT / 2)
        val cy = layout.screenY(Geometry.PAUSE_BOTTOM / 2)
        val barW = layout.size(0.013)
        val barH = layout.size(0.046)
        fill.color = withAlpha(theme.SUBTLE, 0.45f)
        for (s in floatArrayOf(-1f, 1f)) {
            val x = cx + s * barW
            canvas.drawRoundRect(x - barW / 2, cy - barH / 2, x + barW / 2, cy + barH / 2, barW / 3, barW / 3, fill)
        }
    }

    /** 拍子格線：小節頭最粗、每拍中等、細分（目前的吸附單位）用虛線，右邊標第幾拍 */
    private fun drawGrid(canvas: Canvas, layout: PlayLayout, sweep: Sweep, timing: Timing, from: Long, to: Long, snap: SnapDivision) {
        val beats = timing.beats
        if (beats.size < 2) return
        var i = lowerBound(beats, from - (beats[1] - beats[0]).coerceAtLeast(1)) .coerceAtLeast(0)
        val left = layout.screenX(0.0)
        val right = layout.screenX(1.0)
        val labels = beatLabels
        text.textSize = layout.size(0.04)
        text.textAlign = Paint.Align.RIGHT
        while (i < beats.size && beats[i] <= to) {
            val t = beats[i]
            if (t >= from) {
                val head = labels?.isBarHead(i) == true
                stroke.strokeWidth = layout.size(if (head) 0.006 else 0.003)
                stroke.color = withAlpha(theme.SUBTLE, if (head) 0.75f else 0.4f)
                val y = layout.screenY(sweep.yAt(t))
                canvas.drawLine(left, y, right, y, stroke)
                drawBeatLabel(canvas, layout, labels?.label(i) ?: "", right - layout.size(0.02), y - layout.size(0.01))
            }
            val division = if (snap == SnapDivision.OFF || snap == SnapDivision.WHOLE) 1 else snap.division
            if (division > 1 && i + 1 < beats.size) {
                stroke.strokeWidth = layout.size(0.0022)
                stroke.color = withAlpha(theme.SUBTLE, 0.28f)
                stroke.pathEffect = DashPathEffect(floatArrayOf(layout.size(0.012), layout.size(0.012)), 0f)
                for (k in 1 until division) {
                    val sub = beats[i] + (beats[i + 1] - beats[i]) * k / division
                    if (sub < from || sub > to) continue
                    val y = layout.screenY(sweep.yAt(sub))
                    canvas.drawLine(left, y, right, y, stroke)
                }
                stroke.pathEffect = null
            }
            i++
        }
        text.textAlign = Paint.Align.LEFT
    }

    /**
     * 「第幾拍」靠右對齊在 [right]、基線在 [baseline]。初雪右上的樹枝、麻雀和右下的腳印會蓋到標籤，
     * 墊一塊背景色的圓角底，標籤一定看得清楚；底只到基線下一點，不蓋到格線
     */
    private fun drawBeatLabel(canvas: Canvas, layout: PlayLayout, label: String, right: Float, baseline: Float) {
        if (snow) {
            val pad = layout.size(0.008)
            val top = baseline + text.ascent() - pad / 2
            val bottom = baseline + pad / 2
            fill.color = theme.BG_TOP
            canvas.drawRoundRect(right - text.measureText(label) - pad, top, right + pad, bottom, pad, pad, fill)
        }
        text.color = withAlpha(theme.SUBTLE, 0.8f)
        canvas.drawText(label, right, baseline, text)
    }

    /** 判定線：兩端不加記號（使用者 2026-12-22） */
    private fun drawJudgeLine(canvas: Canvas, layout: PlayLayout, sweep: Sweep, timeMs: Long) {
        val y = layout.screenY(sweep.yAt(timeMs))
        if (snow) {
            art.drawJudgeLine(canvas, layout, y)
            return
        }
        val w = layout.surfaceWidth.toFloat()
        val glow = layout.size(0.018)
        val core = layout.size(0.0035)
        fill.color = withAlpha(theme.JUDGE_LINE, 0.10f)
        canvas.drawRect(0f, y - glow, w, y + glow, fill)
        fill.color = withAlpha(theme.JUDGE_LINE, 0.18f)
        canvas.drawRect(0f, y - glow / 2.5f, w, y + glow / 2.5f, fill)
        fill.color = theme.JUDGE_LINE
        canvas.drawRect(0f, y - core, w, y + core, fill)
    }

    private fun colorOf(note: Note, tint: Int?): Int = tint ?: when (note) {
        is HoldNote -> theme.HOLD
        is LineNote -> theme.LINE
        is TapNote -> theme.TAP
    }

    private fun drawBody(canvas: Canvas, layout: PlayLayout, sweep: Sweep, note: Note, alpha: Float, tint: Int?) {
        when (note) {
            is HoldNote -> drawHoldBar(canvas, layout, sweep, note, alpha, colorOf(note, tint))
            is LineNote -> drawLineBody(canvas, layout, sweep, note, alpha, colorOf(note, tint))
            is TapNote -> Unit
        }
    }

    private fun drawHoldBar(canvas: Canvas, layout: PlayLayout, sweep: Sweep, note: HoldNote, alpha: Float, color: Int) {
        val sign = if (sweep.directionAt(note.t.toDouble()) == SweepDirection.DOWN) 1.0 else -1.0
        val speed = (sweep.yBot - sweep.yTop) / sweep.periodMs
        val head = sweep.yAt(note.t)
        val end = head + sign * note.durationMs * speed
        val y0 = head.coerceIn(0.0, 1.0)
        val y1 = end.coerceIn(0.0, 1.0)
        if ((y1 - y0) * sign <= 0) return
        val cx = layout.screenX(note.x)
        val half = layout.size(Geometry.HOLD_WIDTH) / 2f
        val top = layout.screenY(minOf(y0, y1))
        val bottom = layout.screenY(maxOf(y0, y1))
        if (snow) {
            art.drawHoldBar(canvas, cx, half * 2, if (sign > 0) top else bottom, if (sign > 0) bottom else top, color, alpha, false)
        } else {
            fill.color = withAlpha(color, 0.30f * alpha)
            canvas.drawRect(cx - half, top, cx + half, bottom, fill)
            fill.color = withAlpha(color, 0.75f * alpha)
            canvas.drawRect(cx - half * 0.3f, top, cx + half * 0.3f, bottom, fill)
        }
        if (end < 0.0 || end > 1.0) {
            val edgeY = layout.screenY(y1) - sign.toFloat() * layout.size(0.03)
            path.reset()
            val a = half * 0.9f
            val s = sign.toFloat()
            path.moveTo(cx - a, edgeY - s * a * 0.5f)
            path.lineTo(cx + a, edgeY - s * a * 0.5f)
            path.lineTo(cx, edgeY + s * a * 0.6f)
            path.close()
            fill.color = withAlpha(theme.HUD, 0.9f * alpha)
            canvas.drawPath(path, fill)
        }
    }

    private fun drawLineBody(canvas: Canvas, layout: PlayLayout, sweep: Sweep, note: LineNote, alpha: Float, color: Int) {
        var px = layout.screenX(note.x)
        var py = layout.screenY(sweep.yAt(note.t))
        if (snow) {
            val unit = layout.size(Geometry.NOTE_RADIUS) / SnowArt.NOTE_UNITS
            for (point in note.points) {
                val x = layout.screenX(point.x)
                val y = layout.screenY(sweep.yAt(point.t))
                art.drawLineSegment(canvas, px, py, x, y, color, alpha)
                px = x
                py = y
            }
            px = layout.screenX(note.x)
            for (point in note.points) {
                val x = layout.screenX(point.x)
                art.drawSparrow(canvas, x, layout.screenY(sweep.yAt(point.t)) - 8f * unit, unit * 0.42f, x >= px, color, alpha)
                px = x
            }
            return
        }
        val band = layout.size(Geometry.LINE_WIDTH)
        val core = layout.size(0.006)
        for (point in note.points) {
            val x = layout.screenX(point.x)
            val y = layout.screenY(sweep.yAt(point.t))
            stroke.strokeWidth = band
            stroke.color = withAlpha(color, 0.30f * alpha)
            canvas.drawLine(px, py, x, y, stroke)
            stroke.strokeWidth = core
            stroke.color = withAlpha(color, 0.95f * alpha)
            canvas.drawLine(px, py, x, y, stroke)
            px = x
            py = y
        }
        val dot = layout.size(Geometry.LINE_DOT_RADIUS)
        fill.color = withAlpha(color, 0.95f * alpha)
        for (point in note.points) canvas.drawCircle(layout.screenX(point.x), layout.screenY(sweep.yAt(point.t)), dot, fill)
    }

    private fun drawHead(canvas: Canvas, layout: PlayLayout, sweep: Sweep, note: Note, alpha: Float, tint: Int?) {
        val r = layout.size(Geometry.NOTE_RADIUS)
        val cx = layout.screenX(note.x)
        val cy = layout.screenY(sweep.yAt(note.t))
        val color = colorOf(note, tint)
        if (snow) {
            val unit = r / SnowArt.NOTE_UNITS
            when (note) {
                is HoldNote -> art.drawHoldHead(canvas, cx, cy, unit, color, alpha, false)
                is LineNote -> art.drawSparrow(canvas, cx + 2f * unit, cy + 4f * unit, unit * 0.82f, (note.points.firstOrNull()?.let { layout.screenX(it.x) } ?: cx) >= cx, color, alpha)
                is TapNote -> art.drawTap(canvas, cx, cy, unit, color, alpha, false)
            }
            return
        }
        fill.color = withAlpha(color, 0.22f * alpha)
        canvas.drawCircle(cx, cy, r * 1.15f, fill)
        fill.color = withAlpha(color, 0.85f * alpha)
        canvas.drawCircle(cx, cy, r * 0.78f, fill)
        fill.color = withAlpha(theme.HUD, 0.9f * alpha)
        canvas.drawCircle(cx, cy, r * 0.28f, fill)
    }

    /** 想加的位置畫紅色虛框，擋到的點或長條標紅（design S8〈手動加點違反規則時〉） */
    private fun drawReject(canvas: Canvas, layout: PlayLayout, sweep: Sweep, mark: RejectMark, from: Long, to: Long) {
        val red = theme.GOOD
        stroke.strokeWidth = layout.size(0.007)
        stroke.color = red
        for (blocker in mark.blockers) {
            if (blocker.t < from || blocker.t >= to) continue
            drawBody(canvas, layout, sweep, blocker, 0.9f, red)
            drawHead(canvas, layout, sweep, blocker, 0.9f, red)
            stroke.color = red
            canvas.drawCircle(layout.screenX(blocker.x), layout.screenY(sweep.yAt(blocker.t)), layout.size(Geometry.NOTE_RADIUS * 1.35), stroke)
        }
        val note = mark.note
        if (note.t < from || note.t >= to) return
        if (note is LineNote) drawBody(canvas, layout, sweep, note, 0.9f, red)
        stroke.pathEffect = DashPathEffect(floatArrayOf(layout.size(0.016), layout.size(0.012)), 0f)
        stroke.color = red
        val cx = layout.screenX(note.x)
        val cy = layout.screenY(sweep.yAt(note.t))
        val half = layout.size(Geometry.NOTE_RADIUS * 1.2)
        canvas.drawRect(cx - half, cy - half, cx + half, cy + half, stroke)
        if (note is HoldNote) {
            val sign = if (sweep.directionAt(note.t.toDouble()) == SweepDirection.DOWN) 1.0 else -1.0
            val end = (sweep.yAt(note.t) + sign * note.durationMs * (sweep.yBot - sweep.yTop) / sweep.periodMs).coerceIn(0.0, 1.0)
            canvas.drawLine(cx, cy, cx, layout.screenY(end), stroke)
        }
        stroke.pathEffect = null
    }

    private fun drawHeader(canvas: Canvas, layout: PlayLayout, sweep: Sweep, c: EditorController) {
        val page = c.page
        val index = page.passIndex - c.firstPassIndex + 1
        val (from, to) = page.labelSpan(c.state.rangeStartMs, c.state.rangeEndMs)
        val dir = resources.getString(if (page.direction == SweepDirection.DOWN) R.string.s8_sweep_down else R.string.s8_sweep_up)
        text.textAlign = Paint.Align.LEFT
        text.textSize = layout.size(0.045)
        text.color = theme.HUD
        canvas.drawText(
            resources.getString(R.string.s8_pass_header, index, clock(from), clock(to), dir),
            layout.screenX(Geometry.PAUSE_RIGHT + 0.01),
            layout.screenY(0.08),
            text,
        )
    }

    private fun drawNotice(canvas: Canvas, layout: PlayLayout, message: String) {
        text.textSize = layout.size(0.042)
        val width = text.measureText(message) + layout.size(0.06)
        val height = layout.size(0.085)
        val left = layout.left + (layout.width - width) / 2
        val top = layout.screenY(0.9)
        fill.color = withAlpha(theme.BG_TOP, 0.92f)
        canvas.drawRoundRect(left, top, left + width, top + height, height / 4, height / 4, fill)
        stroke.strokeWidth = layout.size(0.003)
        stroke.color = withAlpha(theme.SUBTLE, 0.8f)
        canvas.drawRoundRect(left, top, left + width, top + height, height / 4, height / 4, stroke)
        text.color = theme.HUD
        canvas.drawText(message, left + layout.size(0.03), top + height * 0.66f, text)
    }

    private fun lowerBound(beats: List<Long>, value: Long): Int {
        var low = 0
        var high = beats.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (beats[mid] < value) low = mid + 1 else high = mid
        }
        return low
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    companion object {
        const val NEXT_ALPHA = AppTheme.NEXT_PASS_ALPHA

        /** 一般畫面是「分:秒」，修改要對到拍子，顯示到 0.1 秒（design S8） */
        fun clock(ms: Long): String {
            val tenths = Math.floorDiv(Math.abs(ms), 100L)
            val sign = if (ms < 0 && tenths > 0) "-" else ""
            return String.format(Locale.US, "%s%d:%02d.%d", sign, tenths / 600, tenths / 10 % 60, tenths % 10)
        }

        /** S8 下方的「目前時間 / 範圍結束」：和上方的趟、S3、S31 一樣用歌曲裡的實際時間 */
        fun position(timeMs: Long, rangeEndMs: Long): String = "${clock(timeMs)} / ${clock(rangeEndMs)}"
    }
}

/** 每拍標「第幾拍」：小節頭是第 1 拍（`timing.bars` 是小節頭在 `beats` 的位置） */
internal class BeatLabels(timing: Timing, private val resources: Resources) {
    private val bars = timing.bars.toIntArray()
    private val cache = HashMap<Int, String>()

    fun isBarHead(beatIndex: Int): Boolean = java.util.Arrays.binarySearch(bars, beatIndex) >= 0

    fun label(beatIndex: Int): String {
        val pos = java.util.Arrays.binarySearch(bars, beatIndex)
        val head = if (pos >= 0) bars[pos] else if (-pos - 2 >= 0) bars[-pos - 2] else 0
        val n = beatIndex - head + 1
        return cache.getOrPut(n) { resources.getString(R.string.s8_beat, n) }
    }
}
