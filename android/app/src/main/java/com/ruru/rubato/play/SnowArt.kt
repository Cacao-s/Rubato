package com.ruru.rubato.play

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.sin

/**
 * 「初雪」的繪製（design-style〈定案：使用者的組合〉；形狀照 `design-style-preview-3.html` 的 `mockMix`）。
 * 形狀都在「設計稿單位」裡畫：遊玩區高 900 單位，一個單位 = `layout.size(1.0) / 900` 像素；
 * 點的形狀以半徑 54 單位為準，呼叫端傳 `s = 點的半徑 / 54`。
 * 每格不配置新物件（漸層在 [configure] 建一次，路徑和畫筆重複使用）。
 */
class SnowArt {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val bgPaint = Paint()
    private val dawnPaint = Paint()
    private val blobPaint = Paint()
    private val warmPaint = Paint()
    private val glowPaint = Paint()
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val rect = RectF()
    private val src = android.graphics.Rect()

    private val arm = Path().apply {
        moveTo(0f, 0f); lineTo(0f, -50f)
        moveTo(0f, -20f); lineTo(-14f, -33f)
        moveTo(0f, -20f); lineTo(14f, -33f)
        moveTo(0f, -35f); lineTo(-10f, -45f)
        moveTo(0f, -35f); lineTo(10f, -45f)
    }
    private val mini = Path().apply {
        moveTo(0f, -11f); lineTo(0f, 11f)
        moveTo(-9.5f, -5.5f); lineTo(9.5f, 5.5f)
        moveTo(-9.5f, 5.5f); lineTo(9.5f, -5.5f)
    }

    private var configured: PlayLayout? = null
    private var k = 1f

    /** 不是遊玩區（例如說明畫面的小範例）時，直接指定一個設計稿單位等於幾個像素 */
    fun useUnit(pixelsPerUnit: Float) {
        configured = null
        k = pixelsPerUnit
    }

    fun configure(layout: PlayLayout) {
        if (configured === layout) return
        configured = layout
        k = layout.size(1.0) / DESIGN_HEIGHT
        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, layout.surfaceHeight.toFloat(),
            intArrayOf(0xFFE9EEF5.toInt(), FirstSnowTheme.BG_TOP, FirstSnowTheme.BG_TOP, FirstSnowTheme.BG_BOTTOM),
            floatArrayOf(0f, 0.18f, 0.78f, 1f), Shader.TileMode.CLAMP,
        )
        dawnPaint.shader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(alpha(FirstSnowTheme.DAWN, 0.85f), alpha(0xFFFFE8CC.toInt(), 0.4f), alpha(0xFFFFE8CC.toInt(), 0f)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
        )
        blobPaint.shader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(alpha(FirstSnowTheme.SHADOW_BLOB, 0.75f), alpha(FirstSnowTheme.SHADOW_BLOB, 0f)),
            null, Shader.TileMode.CLAMP,
        )
        warmPaint.shader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(alpha(FirstSnowTheme.LINE_WARM, 0.6f), alpha(FirstSnowTheme.LINE_WARM, 0f)),
            null, Shader.TileMode.CLAMP,
        )
        glowPaint.shader = LinearGradient(
            0f, -1f, 0f, 1f,
            intArrayOf(alpha(FirstSnowTheme.FROST, 0f), alpha(FirstSnowTheme.FROST, 0.5f), alpha(FirstSnowTheme.FROST, 0f)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
        )
    }

    /**
     * 背景：[image] 是主題包的背景圖（D-24、D-25），有的話整張貼上、不畫程式的裝飾；
     * 沒有就畫漸層、左上晨光，以及兩側和角落的裝飾（中間 80%×60% 保持乾淨）。
     */
    fun drawBackground(canvas: Canvas, layout: PlayLayout, image: Bitmap?) {
        configure(layout)
        canvas.drawRect(0f, 0f, layout.surfaceWidth.toFloat(), layout.surfaceHeight.toFloat(), bgPaint)
        if (image != null) {
            src.set(0, 0, image.width, image.height)
            rect.set(layout.left, layout.top, layout.left + layout.width, layout.top + layout.height)
            canvas.drawBitmap(image, src, rect, imagePaint)
            return
        }
        canvas.save()
        canvas.translate(0f, layout.top)
        canvas.scale(1360f * k, 765f * k)
        canvas.drawRect(0f, 0f, 1f, 1f, dawnPaint)
        canvas.restore()
        canvas.save()
        canvas.translate(0f, layout.top)
        canvas.scale(k, k)
        drawLeftDecor(canvas)
        canvas.restore()
        canvas.save()
        canvas.translate(layout.surfaceWidth - SIDE_WIDTH * k, layout.top)
        canvas.scale(k, k)
        drawRightDecor(canvas)
        canvas.restore()
    }

    private fun blob(canvas: Canvas, cx: Float, cy: Float, rx: Float, ry: Float) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(rx * 1.2f, ry * 1.2f)
        canvas.drawCircle(0f, 0f, 1f, blobPaint)
        canvas.restore()
    }

    private fun twig(canvas: Canvas, color: Int, width: Float, alpha: Float, x0: Float, y0: Float, cx: Float, cy: Float, x1: Float, y1: Float) {
        stroke.color = alpha(color, alpha)
        stroke.strokeWidth = width
        path.reset()
        path.moveTo(x0, y0)
        path.quadTo(cx, cy, x1, y1)
        canvas.drawPath(path, stroke)
    }

    private fun drawLeftDecor(c: Canvas) {
        blob(c, 60f, 820f, 200f, 50f)
        blob(c, 20f, 470f, 50f, 140f)
        twig(c, FirstSnowTheme.BRANCH, 7f, 1f, -10f, 120f, 70f, 110f, 150f, 70f)
        twig(c, FirstSnowTheme.BRANCH, 4f, 1f, 60f, 112f, 96f, 150f, 132f, 156f)
        twig(c, FirstSnowTheme.BRANCH, 3f, 1f, 110f, 86f, 134f, 60f, 168f, 54f)
        twig(c, 0xFFFFFFFF.toInt(), 5f, 0.95f, -10f, 115f, 70f, 105f, 150f, 65f)
        twig(c, 0xFFFFFFFF.toInt(), 3f, 0.95f, 60f, 107f, 96f, 145f, 132f, 151f)
        fill.color = alpha(FirstSnowTheme.LEAF, 0.75f)
        leaf(c, 30f, 560f, 44f, 21f, -30f)
        leaf(c, 92f, 610f, 40f, 19f, 25f)
        leaf(c, 38f, 672f, 46f, 21f, 10f)
        leaf(c, 116f, 540f, 32f, 15f, -50f)
        leaf(c, 22f, 740f, 40f, 18f, -10f)
        camellia(c, 66f, 576f, 0.44f, FirstSnowTheme.TAP, 1f, false, 1.9f)
        camellia(c, 132f, 640f, 0.34f, FirstSnowTheme.TAP, 1f, false, 1.9f)
        camellia(c, 40f, 700f, 0.30f, FirstSnowTheme.TAP, 1f, false, 1.9f)
    }

    private fun leaf(c: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, degrees: Float) {
        c.save()
        c.rotate(degrees, cx, cy)
        rect.set(cx - rx, cy - ry, cx + rx, cy + ry)
        c.drawOval(rect, fill)
        c.restore()
    }

    private fun drawRightDecor(c: Canvas) {
        blob(c, 1520f, 790f, 220f, 46f)
        blob(c, 1580f, 420f, 60f, 160f)
        twig(c, FirstSnowTheme.BRANCH, 7f, 1f, 1610f, 150f, 1530f, 130f, 1452f, 96f)
        twig(c, FirstSnowTheme.BRANCH, 4f, 1f, 1530f, 134f, 1500f, 168f, 1462f, 176f)
        twig(c, 0xFFFFFFFF.toInt(), 5f, 0.95f, 1610f, 145f, 1530f, 125f, 1452f, 91f)
        sparrow(c, 1500f, 104f, 0.24f, true, FirstSnowTheme.LINE, 0.55f)
        sparrow(c, 1546f, 118f, 0.22f, false, FirstSnowTheme.LINE, 0.55f)
        stroke.color = FirstSnowTheme.FOOTPRINT
        stroke.strokeWidth = 2.4f
        for ((x, y) in arrayOf(1440f to 780f, 1470f to 760f, 1500f to 782f, 1530f to 762f)) {
            path.reset()
            path.moveTo(x, y); path.rLineTo(0f, -12f)
            path.moveTo(x, y); path.rLineTo(-7f, -9f)
            path.moveTo(x, y); path.rLineTo(7f, -9f)
            c.drawPath(path, stroke)
        }
    }

    /** 判定線（design-style〈初雪〉）：深灰藍細線、上下一層淡冰藍光、左端一團暖橘的光、兩端小三角和一粒小雪花 */
    fun drawJudgeLine(canvas: Canvas, layout: PlayLayout, y: Float, down: Boolean) {
        configure(layout)
        val w = layout.surfaceWidth.toFloat()
        canvas.save()
        canvas.translate(0f, y)
        canvas.scale(480f * k, 60f * k)
        canvas.drawCircle(0f, 0f, 1f, warmPaint)
        canvas.restore()
        canvas.save()
        canvas.translate(0f, y)
        canvas.scale(1f, 20f * k)
        canvas.drawRect(0f, -1f, w, 1f, glowPaint)
        canvas.restore()
        fill.color = FirstSnowTheme.JUDGE_LINE
        canvas.drawRect(0f, y - 1.5f * k, w, y + 1.5f * k, fill)
        val s = if (down) 1f else -1f
        val margin = 28f * k
        for (x in floatArrayOf(margin, w - margin)) {
            path.reset()
            path.moveTo(x - 12f * k, y - s * 10f * k)
            path.lineTo(x + 12f * k, y - s * 10f * k)
            path.lineTo(x, y + s * 16f * k)
            path.close()
            canvas.drawPath(path, fill)
            canvas.save()
            canvas.translate(x, y - s * 30f * k)
            canvas.scale(0.8f * k, 0.8f * k)
            stroke.color = FirstSnowTheme.JUDGE_LINE
            stroke.strokeWidth = 2.6f
            canvas.drawPath(mini, stroke)
            canvas.restore()
        }
    }

    /** 點擊：山茶，雙層五瓣、中間金色花蕊。[tinted]（過了時間還沒判定）整朵變成 [color] 的灰 */
    fun drawTap(canvas: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float, tinted: Boolean) {
        camellia(canvas, cx, cy, s, color, alpha, tinted, 1.5f)
    }

    private fun camellia(c: Canvas, cx: Float, cy: Float, s: Float, color: Int, a: Float, tinted: Boolean, edge: Float) {
        c.save()
        c.translate(cx, cy)
        c.scale(s, s)
        fill.color = alpha(color, a)
        for (i in 0 until 5) {
            val ang = Math.toRadians(-90.0 + 72.0 * i)
            c.drawCircle((cos(ang) * 25).toFloat(), (sin(ang) * 25).toFloat(), 25f, fill)
        }
        fill.color = alpha(if (tinted) 0xFF000000.toInt() else 0xFF5A0F26.toInt(), 0.35f * a)
        for (i in 0 until 5) {
            val ang = Math.toRadians(-90.0 + 72.0 * i)
            c.drawCircle((cos(ang) * 13).toFloat(), (sin(ang) * 13).toFloat(), 14f, fill)
        }
        stroke.color = alpha(0xFFFFFFFF.toInt(), 0.35f * a)
        stroke.strokeWidth = edge
        c.drawCircle(0f, 0f, 24f, stroke)
        fill.color = alpha(if (tinted) 0xFFD9D7DC.toInt() else FirstSnowTheme.GOLD, a)
        c.drawCircle(0f, 0f, 12f, fill)
        fill.color = alpha(if (tinted) 0xFFEFEEF1.toInt() else FirstSnowTheme.GOLD_LIGHT, a)
        c.drawCircle(-5f, -4f, 2.6f, fill)
        c.drawCircle(5f, -3f, 2.6f, fill)
        c.drawCircle(0f, 5f, 2.6f, fill)
        c.restore()
    }

    /** 長按的頭：樹枝狀雪花（線條加粗到 9，手機上才看得清楚），中間一個小六角加一粒金點 */
    fun drawHoldHead(canvas: Canvas, cx: Float, cy: Float, s: Float, color: Int, alpha: Float, tinted: Boolean) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(s, s)
        fill.color = alpha(color, 0.14f * alpha)
        hexagon(canvas, 46f)
        stroke.color = alpha(color, alpha)
        stroke.strokeWidth = 9f
        for (i in 0 until 6) {
            canvas.save()
            canvas.rotate(60f * i)
            canvas.drawPath(arm, stroke)
            canvas.restore()
        }
        fill.color = alpha(color, alpha)
        hexagon(canvas, 14f)
        fill.color = alpha(if (tinted) 0xFFD9D7DC.toInt() else FirstSnowTheme.GOLD, alpha)
        canvas.drawCircle(0f, 0f, 5.5f, fill)
        canvas.restore()
    }

    private fun hexagon(c: Canvas, r: Float) {
        path.reset()
        for (i in 0 until 6) {
            val ang = Math.toRadians(-90.0 + 60.0 * i)
            val x = (cos(ang) * r).toFloat()
            val y = (sin(ang) * r).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        c.drawPath(path, fill)
    }

    /**
     * 長按的長條：六角冰柱（兩側棱面深、中間淡、橫向環紋、左棱一線金光），從頭那端往尾端淡出。
     * [headY] 是頭那端的 y，[tailY] 是另一端；寬 [width] 像素。
     */
    fun drawHoldBar(canvas: Canvas, cx: Float, width: Float, headY: Float, tailY: Float, color: Int, alpha: Float, tinted: Boolean) {
        val u = width / 62f
        val sign = if (tailY >= headY) 1f else -1f
        val length = kotlin.math.abs(tailY - headY)
        if (length <= 0f) return
        val left = cx - width / 2
        val right = cx + width / 2
        val slices = (length / (40f * u)).toInt().coerceIn(4, 16)
        for (i in 0 until slices) {
            val t0 = i.toFloat() / slices
            val t1 = (i + 1).toFloat() / slices
            val f = alpha * (1f - 0.88f * (t0 + t1) / 2f)
            val ya = headY + sign * length * t0
            val yb = headY + sign * length * t1
            val top = minOf(ya, yb)
            val bottom = maxOf(ya, yb)
            fill.color = alpha(color, 0.07f * f)
            canvas.drawRect(left, top, right, bottom, fill)
            fill.color = alpha(color, 0.30f * f)
            canvas.drawRect(left, top, left + 14f * u, bottom, fill)
            canvas.drawRect(right - 14f * u, top, right, bottom, fill)
            fill.color = alpha(color, 0.10f * f)
            canvas.drawRect(left + 14f * u, top, right - 14f * u, bottom, fill)
            stroke.color = alpha(color, 0.5f * f)
            stroke.strokeWidth = 2f * u
            stroke.strokeCap = Paint.Cap.BUTT
            canvas.drawLine(left + 14f * u, top, left + 14f * u, bottom, stroke)
            canvas.drawLine(right - 14f * u, top, right - 14f * u, bottom, stroke)
            stroke.strokeCap = Paint.Cap.ROUND
        }
        var d = 15f * u
        stroke.strokeWidth = 1.6f * u
        while (d < length) {
            stroke.color = alpha(color, 0.35f * alpha * (1f - 0.88f * d / length))
            val y = headY + sign * d
            canvas.drawLine(left + 14f * u, y, right - 14f * u, y, stroke)
            d += 30f * u
        }
        val goldFrom = 50f * u
        if (!tinted && length > goldFrom) {
            val goldTo = minOf(310f * u, length)
            stroke.color = alpha(FirstSnowTheme.GOLD, 0.7f * alpha)
            stroke.strokeWidth = 3f * u
            val x = left + 5f * u
            canvas.drawLine(x, headY + sign * goldFrom, x, headY + sign * goldTo, stroke)
        }
    }

    /** 畫線的一段：半透明的帶子（寬 0.025 ＝ 22.5 單位）加中間一條細枝，枝上一層薄雪 */
    fun drawLineSegment(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, color: Int, alpha: Float) {
        stroke.color = alpha(color, 0.12f * alpha)
        stroke.strokeWidth = 22.5f * k
        canvas.drawLine(x0, y0, x1, y1, stroke)
        stroke.color = alpha(color, 0.95f * alpha)
        stroke.strokeWidth = 4f * k
        canvas.drawLine(x0, y0, x1, y1, stroke)
        stroke.color = alpha(0xFFFFFFFF.toInt(), 0.9f * alpha)
        stroke.strokeWidth = 2.5f * k
        canvas.drawLine(x0, y0 - 4f * k, x1, y1 - 4f * k, stroke)
    }

    /** 同時要按的兩個點之間：一根很細的枯枝，中間一個小杈 */
    fun drawConnector(canvas: Canvas, x0: Float, x1: Float, y: Float, alpha: Float) {
        stroke.color = alpha(FirstSnowTheme.BRANCH, 0.7f * alpha)
        stroke.strokeWidth = 2.5f * k
        canvas.drawLine(x0, y, x1, y, stroke)
        val mid = (x0 + x1) / 2
        canvas.drawLine(mid, y, mid + 16f * k, y - 12f * k, stroke)
    }

    /** 麻雀：[facingRight] 是往右看；[s] 是形狀縮放（頭 0.82、後面的點 0.42，乘上 [unit]） */
    fun drawSparrow(canvas: Canvas, x: Float, y: Float, s: Float, facingRight: Boolean, color: Int, alpha: Float) {
        sparrow(canvas, x, y, s, facingRight, color, alpha)
    }

    private fun sparrow(c: Canvas, x: Float, y: Float, s: Float, facingRight: Boolean, color: Int, a: Float) {
        c.save()
        c.translate(x, y)
        c.scale(if (facingRight) s else -s, s)
        fill.color = alpha(color, a)
        path.reset()
        path.moveTo(-40f, 8f); path.lineTo(-68f, -6f); path.lineTo(-62f, 22f); path.close()
        c.drawPath(path, fill)
        oval(c, -4f, 8f, 46f, 38f)
        c.drawCircle(24f, -20f, 26f, fill)
        fill.color = alpha(0xFF000000.toInt(), 0.18f * a)
        oval(c, -14f, 4f, 24f, 15f)
        fill.color = alpha(0xFFFFFFFF.toInt(), 0.2f * a)
        oval(c, 4f, 28f, 28f, 13f)
        fill.color = alpha(0xFFF2EEE8.toInt(), a)
        oval(c, 30f, -12f, 12f, 8f)
        fill.color = alpha(0xFF1A1008.toInt(), a)
        c.drawCircle(32f, -26f, 4f, fill)
        fill.color = alpha(0xFF2E1A0C.toInt(), a)
        path.reset()
        path.moveTo(48f, -24f); path.lineTo(62f, -19f); path.lineTo(48f, -14f); path.close()
        c.drawPath(path, fill)
        c.restore()
    }

    private fun oval(c: Canvas, cx: Float, cy: Float, rx: Float, ry: Float) {
        rect.set(cx - rx, cy - ry, cx + rx, cy + ry)
        c.drawOval(rect, fill)
    }

    /**
     * 按到的特效（design-style：6 片小雪花＋6 粒雪粉，Perfect 再多 2 片山茶花瓣，共 14 個粒子）：
     * 一個淡藍的擴散圈；[p] 是 0～1 的進度，[r] 是點的半徑像素。
     */
    fun drawBurst(canvas: Canvas, cx: Float, cy: Float, r: Float, size: Float, p: Float, perfect: Boolean) {
        val s = r / NOTE_UNITS
        val fade = 1f - p
        stroke.color = alpha(FirstSnowTheme.FROST, 0.7f * fade)
        stroke.strokeWidth = 3f * s
        canvas.drawCircle(cx, cy, r * size * (0.9f + 0.9f * p), stroke)
        val d = r * size * (0.6f + 1.4f * p)
        stroke.color = alpha(FirstSnowTheme.FLAKE, fade)
        stroke.strokeWidth = 2.6f
        for (i in 0 until 6) {
            val ang = Math.toRadians(60.0 * i)
            canvas.save()
            canvas.translate(cx + (cos(ang) * d).toFloat(), cy + (sin(ang) * d).toFloat())
            val f = s * size * (if (i % 2 == 0) 1f else 0.8f) * 1.2f
            canvas.scale(f, f)
            canvas.drawPath(mini, stroke)
            canvas.restore()
        }
        fill.color = alpha(FirstSnowTheme.DUST, fade)
        for (i in 0 until 6) {
            val ang = Math.toRadians(30.0 + 60.0 * i)
            canvas.drawCircle(cx + (cos(ang) * d * 0.73f).toFloat(), cy + (sin(ang) * d * 0.73f).toFloat(), (if (i % 2 == 0) 5f else 4f) * s * size, fill)
        }
        if (perfect) {
            fill.color = alpha(FirstSnowTheme.TAP, fade)
            for (deg in floatArrayOf(45f, 215f)) {
                val ang = Math.toRadians(deg.toDouble())
                canvas.save()
                canvas.translate(cx + (cos(ang) * d * 1.4f).toFloat(), cy + (sin(ang) * d * 1.4f).toFloat())
                canvas.rotate(deg - 10f)
                canvas.scale(s * size, s * size)
                oval(canvas, 0f, 0f, 11f, 7f)
                canvas.restore()
            }
        }
    }

    private fun alpha(color: Int, a: Float): Int {
        val v = ((color ushr 24) * a.coerceIn(0f, 1f)).toInt()
        return (v shl 24) or (color and 0x00FFFFFF)
    }

    companion object {
        const val DESIGN_HEIGHT = 900f
        const val NOTE_UNITS = 54f
        const val SIDE_WIDTH = 1600f
    }
}
