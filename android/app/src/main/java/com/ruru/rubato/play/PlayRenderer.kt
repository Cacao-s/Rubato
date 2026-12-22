package com.ruru.rubato.play

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.Note
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.geometry.appearMs
import com.ruru.rubato.core.geometry.approachProgress
import com.ruru.rubato.core.geometry.directionAt
import com.ruru.rubato.core.geometry.headY
import com.ruru.rubato.core.geometry.isInCurrentPass
import com.ruru.rubato.core.geometry.y
import com.ruru.rubato.core.geometry.yAt
import com.ruru.rubato.core.judge.Grade
import com.ruru.rubato.core.judge.NoteState
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** 這一格要畫的東西（D-19 的「場景」）；畫面執行緒自己留一份，每格更新 */
class PlayScene(val game: PlayGame, val title: String, val silent: Boolean) {
    val frame = PlayGame.Frame(game.notes.size)

    /** 畫面上的文字依目前語言，由 S5 的 Composable 填入（D-27） */
    @Volatile
    var difficultyLabel: String = ""

    /** 沒有聲音時歌名前面加註，%1$s 是歌名 */
    @Volatile
    var silentTitleFormat: String = "%1\$s"

    /** 這一格預計顯示時的歌曲時間（D-21） */
    var displayMs = 0.0

    /** 遊玩畫面上的量測文字（試玩設定打開才有） */
    var stats: List<String> = emptyList()
}

/**
 * 遊玩區的繪製（D-19：獨立的 `draw(canvas, 場景, 主題)`，SurfaceView 和之後的測試都呼叫它）。
 * 繪製順序照 design〈版面與尺寸〉：背景 → 判定線 → 長條、畫線 → 點擊和各種頭（越早要按的畫在越上面）
 * → 特效 → 判定文字 → 資訊帶的字。暫停鍵是 Compose 疊在上面（D-19），這裡不畫。
 *
 * 每格不配置新物件（字串除外的量測文字每半秒換一次），避免 GC 讓畫面頓一下。
 */
class PlayRenderer(private val backgroundImage: Bitmap? = null, private val scoreTypeface: Typeface? = null) {
    private val theme = AppTheme
    private val snow: Boolean = AppTheme.colors.art == ThemeArt.FIRST_SNOW
    private val art = SnowArt()

    private val bgPaint = Paint()
    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val imageSrc = Rect()
    private val imageDst = RectF()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        color = AppTheme.BG_TOP
    }
    private val path = Path()
    private val arc = RectF()
    private val digits = CharArray(16)

    private var configured: PlayLayout? = null
    private var stars = FloatArray(0)
    private var digitCell = 0f
    private var titleShown = ""
    private var titleSource = ""

    fun draw(canvas: Canvas, layout: PlayLayout, scene: PlayScene) {
        configure(layout)
        val now = scene.displayMs
        if (snow) {
            art.drawBackground(canvas, layout, backgroundImage)
        } else if (backgroundImage != null) {
            canvas.drawBitmap(backgroundImage, imageSrc, imageDst, imagePaint)
        } else {
            canvas.drawRect(0f, 0f, layout.surfaceWidth.toFloat(), layout.surfaceHeight.toFloat(), bgPaint)
            drawStars(canvas)
        }
        drawProgress(canvas, layout, scene, now)
        drawJudgeLine(canvas, layout, scene, now)

        val game = scene.game
        val windowStart = now - game.maxSpanMs - game.judgeConfig.goodMs - 300
        val windowEnd = now + game.tPre.passes * game.sweep.periodMs + 50
        val lo = lowerBound(game.sortedTimes, windowStart)
        val hi = upperBound(game.sortedTimes, windowEnd)
        for (k in lo until hi) drawBody(canvas, layout, scene, game.order[k], now)
        drawConnectors(canvas, layout, scene, lo, hi, now)
        for (k in hi - 1 downTo lo) drawHead(canvas, layout, scene, game.order[k], now)

        for (effect in scene.frame.effects) drawEffect(canvas, layout, effect, now)
        drawCountdown(canvas, layout, scene, now)
        drawHud(canvas, layout, scene)
        drawStats(canvas, layout, scene)
    }

    /** 分數、連擊、判定文字用主題字型；歌名、難度、量測文字用系統字型（D-26） */
    private fun useScoreFont() {
        if (scoreTypeface == null) return
        text.typeface = scoreTypeface
        text.fontVariationSettings = WEIGHT_SETTINGS
        outline.typeface = scoreTypeface
        outline.fontVariationSettings = WEIGHT_SETTINGS
    }

    private fun useSystemFont() {
        if (scoreTypeface == null) return
        text.typeface = null
        text.fontVariationSettings = null
        outline.typeface = null
        outline.fontVariationSettings = null
    }

    private fun configure(layout: PlayLayout) {
        if (configured === layout) return
        configured = layout
        if (snow) art.configure(layout)
        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, layout.surfaceHeight.toFloat(),
            theme.BG_TOP, theme.BG_BOTTOM, Shader.TileMode.CLAMP,
        )
        backgroundImage?.let {
            val crop = layout.backgroundCrop(it.width, it.height)
            imageSrc.set(crop[0], crop[1], crop[2], crop[3])
            imageDst.set(0f, 0f, layout.surfaceWidth.toFloat(), layout.surfaceHeight.toFloat())
        }
        stars = buildStars(layout)
        useScoreFont()
        text.textSize = layout.size(SCORE_SIZE)
        digitCell = text.measureText("0") * 1.08f
        titleSource = ""
    }

    /** 背景的細節放在遊玩區外面（design-style〈背景的安全範圍〉）；沒有背景圖時畫一些淡淡的星點，有圖時只畫圖 */
    private fun buildStars(layout: PlayLayout): FloatArray {
        val random = java.util.Random(7)
        val w = layout.surfaceWidth.toFloat()
        val h = layout.surfaceHeight.toFloat()
        val out = ArrayList<Float>()
        val sideBand = maxOf(layout.left, layout.width * 0.05f)
        repeat(90) {
            val left = random.nextBoolean()
            val x = if (left) random.nextFloat() * sideBand else w - random.nextFloat() * sideBand
            val y = random.nextFloat() * h
            out += x
            out += y
            out += layout.size(0.002 + random.nextFloat() * 0.004)
            out += 0.15f + random.nextFloat() * 0.45f
        }
        return out.toFloatArray()
    }

    private fun drawStars(canvas: Canvas) {
        var i = 0
        while (i < stars.size) {
            fill.color = withAlpha(theme.JUDGE_LINE, stars[i + 3])
            canvas.drawCircle(stars[i], stars[i + 1], stars[i + 2], fill)
            i += 4
        }
    }

    /** 這一局走到哪：遊玩區最上緣一條細線（design S5〈顯示〉） */
    private fun drawProgress(canvas: Canvas, layout: PlayLayout, scene: PlayScene, now: Double) {
        val game = scene.game
        val progress = ((now - game.rangeStartMs) / (game.rangeEndMs - game.rangeStartMs)).coerceIn(0.0, 1.0)
        val y = layout.top + layout.size(0.006)
        stroke.strokeWidth = layout.size(0.006)
        stroke.color = withAlpha(theme.SUBTLE, 0.25f)
        canvas.drawLine(layout.left, y, layout.left + layout.width, y, stroke)
        stroke.color = withAlpha(theme.ACCENT, 0.8f)
        if (progress > 0) canvas.drawLine(layout.left, y, layout.left + (layout.width * progress).toFloat(), y, stroke)
    }

    /** 判定線：橫跨整個螢幕寬（含兩邊背景），兩端小三角表示方向（design〈判定線〉） */
    private fun drawJudgeLine(canvas: Canvas, layout: PlayLayout, scene: PlayScene, now: Double) {
        val sweep = scene.game.sweep
        val y = layout.screenY(sweep.yAt(now))
        if (snow) {
            art.drawJudgeLine(canvas, layout, y, sweep.directionAt(now) == SweepDirection.DOWN)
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
        val down = sweep.directionAt(now) == SweepDirection.DOWN
        val a = layout.size(0.03)
        val margin = layout.size(0.06)
        drawArrow(canvas, margin, y, a, down)
        drawArrow(canvas, w - margin, y, a, down)
    }

    private fun drawArrow(canvas: Canvas, x: Float, y: Float, size: Float, down: Boolean) {
        val s = if (down) 1f else -1f
        path.reset()
        path.moveTo(x - size * 0.8f, y - s * size * 0.2f)
        path.lineTo(x + size * 0.8f, y - s * size * 0.2f)
        path.lineTo(x, y + s * size)
        path.close()
        fill.color = theme.JUDGE_LINE
        canvas.drawPath(path, fill)
    }

    /** 出現後 0.15 秒淡入；還沒輪到（線要折回來）是 35% 不透明。還沒出現回 0 */
    private fun noteAlpha(note: Note, scene: PlayScene, now: Double): Float {
        val game = scene.game
        val appear = note.appearMs(game.sweep, game.tPre)
        if (now < appear) return 0f
        val fade = ((now - appear) / APPEAR_FADE_MS).coerceIn(0.0, 1.0).toFloat()
        return fade * if (note.isInCurrentPass(game.sweep, now)) 1f else theme.NEXT_PASS_ALPHA
    }

    private fun appearScale(note: Note, scene: PlayScene, now: Double): Float {
        val appear = note.appearMs(scene.game.sweep, scene.game.tPre)
        val fade = ((now - appear) / APPEAR_FADE_MS).coerceIn(0.0, 1.0).toFloat()
        return 0.6f + 0.4f * fade
    }

    /** 過了 Good 還沒判定（判定比畫面晚一點才定）：先畫成灰的 */
    private fun isLate(note: Note, scene: PlayScene, now: Double): Boolean =
        now > note.t + scene.game.judgeConfig.goodMs

    private fun drawBody(canvas: Canvas, layout: PlayLayout, scene: PlayScene, n: Int, now: Double) {
        val note = scene.game.notes[n]
        val state = scene.frame.states[n] ?: return
        if (state == NoteState.DONE) return
        val alpha = if (state == NoteState.ACTIVE) 1f else noteAlpha(note, scene, now)
        if (alpha <= 0f) return
        val late = state == NoteState.PENDING && isLate(note, scene, now)
        when (note) {
            is HoldNote -> drawHoldBar(canvas, layout, scene, note, state, alpha, late, now)
            is LineNote -> drawLineBody(canvas, layout, scene, note, state, alpha, late, now)
            is TapNote -> Unit
        }
    }

    /** 長條：從頭沿著「線那時候前進的方向」伸出去，長度＝長按秒數 × 線的速度；按著時從頭那端被線吃掉 */
    private fun drawHoldBar(
        canvas: Canvas,
        layout: PlayLayout,
        scene: PlayScene,
        note: HoldNote,
        state: NoteState,
        alpha: Float,
        late: Boolean,
        now: Double,
    ) {
        val sweep = scene.game.sweep
        val sign = if (sweep.directionAt(note.t.toDouble()) == SweepDirection.DOWN) 1.0 else -1.0
        val speed = (sweep.yBot - sweep.yTop) / sweep.periodMs
        val head = note.headY(sweep)
        val end = head + sign * note.durationMs * speed
        val start = if (state == NoteState.ACTIVE) head + sign * (now - note.t).coerceAtLeast(0.0) * speed else head
        val y0 = start.coerceIn(0.0, 1.0)
        val y1 = end.coerceIn(0.0, 1.0)
        if ((y1 - y0) * sign <= 0) return
        val color = if (late) theme.MISS else theme.HOLD
        val cx = layout.screenX(note.x)
        val half = layout.size(Geometry.HOLD_WIDTH) / 2f
        val top = layout.screenY(minOf(y0, y1))
        val bottom = layout.screenY(maxOf(y0, y1))
        if (snow) {
            val headEdge = if (sign > 0) top else bottom
            art.drawHoldBar(canvas, cx, half * 2, headEdge, if (sign > 0) bottom else top, color, alpha, late)
        } else {
            fill.color = withAlpha(color, 0.30f * alpha)
            canvas.drawRect(cx - half, top, cx + half, bottom, fill)
            fill.color = withAlpha(color, 0.75f * alpha)
            canvas.drawRect(cx - half * 0.3f, top, cx + half * 0.3f, bottom, fill)
        }
        if (end < 0.0 || end > 1.0) {
            // 長條超出遊玩區邊緣：畫到邊緣為止，邊上一個「還有」的小箭頭（design、WD-07）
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

    /** 畫線：線頭和後面的點用線連起來；跟著畫時走過的線段淡掉 */
    private fun drawLineBody(
        canvas: Canvas,
        layout: PlayLayout,
        scene: PlayScene,
        note: LineNote,
        state: NoteState,
        alpha: Float,
        late: Boolean,
        now: Double,
    ) {
        val sweep = scene.game.sweep
        val color = if (late) theme.MISS else theme.LINE
        var px = layout.screenX(note.x)
        var py = layout.screenY(note.headY(sweep))
        if (snow) {
            drawSparrowLine(canvas, layout, sweep, note, state, alpha, color, now)
            return
        }
        val band = layout.size(Geometry.LINE_WIDTH)
        val coreWidth = layout.size(0.006)
        for (point in note.points) {
            val x = layout.screenX(point.x)
            val y = layout.screenY(point.y(sweep))
            val passed = state == NoteState.ACTIVE && point.t <= now
            val a = alpha * if (passed) 0.25f else 1f
            stroke.strokeWidth = band
            stroke.color = withAlpha(color, 0.30f * a)
            canvas.drawLine(px, py, x, y, stroke)
            stroke.strokeWidth = coreWidth
            stroke.color = withAlpha(color, 0.95f * a)
            canvas.drawLine(px, py, x, y, stroke)
            px = x
            py = y
        }
        val dot = layout.size(Geometry.LINE_DOT_RADIUS)
        for (point in note.points) {
            val passed = state == NoteState.ACTIVE && point.t <= now
            fill.color = withAlpha(color, alpha * if (passed) 0.25f else 0.95f)
            canvas.drawCircle(layout.screenX(point.x), layout.screenY(point.y(sweep)), dot, fill)
        }
    }

    /** 初雪的畫線：細枝加帶子，枝上停著麻雀（頭大、後面的小），麻雀看向前進的方向 */
    private fun drawSparrowLine(canvas: Canvas, layout: PlayLayout, sweep: Sweep, note: LineNote, state: NoteState, alpha: Float, color: Int, now: Double) {
        var px = layout.screenX(note.x)
        var py = layout.screenY(note.headY(sweep))
        for (point in note.points) {
            val x = layout.screenX(point.x)
            val y = layout.screenY(point.y(sweep))
            val passed = state == NoteState.ACTIVE && point.t <= now
            art.drawLineSegment(canvas, px, py, x, y, color, alpha * if (passed) 0.25f else 1f)
            px = x
            py = y
        }
        val unit = layout.size(Geometry.NOTE_RADIUS) / SnowArt.NOTE_UNITS
        px = layout.screenX(note.x)
        for (point in note.points) {
            val x = layout.screenX(point.x)
            val y = layout.screenY(point.y(sweep))
            val passed = state == NoteState.ACTIVE && point.t <= now
            art.drawSparrow(canvas, x, y - 8f * unit, unit * 0.42f, x >= px, color, alpha * if (passed) 0.25f else 1f)
            px = x
        }
    }

    /** 同時要按的點：中間一條很淡的月白細線（design、design-style） */
    private fun drawConnectors(canvas: Canvas, layout: PlayLayout, scene: PlayScene, lo: Int, hi: Int, now: Double) {
        val game = scene.game
        stroke.strokeWidth = layout.size(0.004)
        for (k in lo until hi - 1) {
            if (game.sortedTimes[k] != game.sortedTimes[k + 1]) continue
            val a = game.notes[game.order[k]]
            val b = game.notes[game.order[k + 1]]
            if (scene.frame.states[game.order[k]] != NoteState.PENDING || scene.frame.states[game.order[k + 1]] != NoteState.PENDING) continue
            val alpha = minOf(noteAlpha(a, scene, now), noteAlpha(b, scene, now))
            if (alpha <= 0f) continue
            val y = layout.screenY(a.headY(game.sweep))
            if (snow) {
                art.drawConnector(canvas, layout.screenX(a.x), layout.screenX(b.x), y, alpha)
                continue
            }
            stroke.color = withAlpha(theme.JUDGE_LINE, 0.35f * alpha)
            canvas.drawLine(layout.screenX(a.x), y, layout.screenX(b.x), y, stroke)
        }
    }

    private fun drawHead(canvas: Canvas, layout: PlayLayout, scene: PlayScene, n: Int, now: Double) {
        val game = scene.game
        val note = game.notes[n]
        val state = scene.frame.states[n] ?: return
        if (state == NoteState.DONE) return
        val r = layout.size(Geometry.NOTE_RADIUS)
        if (state == NoteState.ACTIVE) {
            when (note) {
                is HoldNote -> {
                    val cx = layout.screenX(note.x)
                    val cy = layout.screenY(note.headY(game.sweep))
                    if (snow) art.drawHoldHead(canvas, cx, cy, r / SnowArt.NOTE_UNITS, theme.HOLD, 1f, false) else drawStar(canvas, cx, cy, r, theme.HOLD, 1f)
                    // 剩餘環：逆時針減少，減完＝長按結束
                    val remaining = (1.0 - (now - note.t) / note.durationMs).coerceIn(0.0, 1.0).toFloat()
                    drawRing(canvas, cx, cy, r * 1.08f, layout.size(0.012), theme.HUD, 1f, -360f * remaining)
                }
                is LineNote -> drawFollower(canvas, layout, scene, note, now, r)
                is TapNote -> Unit
            }
            return
        }
        val alpha = noteAlpha(note, scene, now)
        if (alpha <= 0f) return
        val late = isLate(note, scene, now)
        val scale = appearScale(note, scene, now)
        val color = when {
            late -> theme.MISS
            note is HoldNote -> theme.HOLD
            note is LineNote -> theme.LINE
            else -> theme.TAP
        }
        val cx = layout.screenX(note.x)
        val cy = layout.screenY(note.headY(game.sweep))
        val headAlpha = alpha * if (late) 0.6f else 1f
        if (snow) {
            val unit = r * scale / SnowArt.NOTE_UNITS
            when (note) {
                is HoldNote -> art.drawHoldHead(canvas, cx, cy, unit, color, headAlpha, late)
                is LineNote -> {
                    val firstX = note.points.firstOrNull()?.let { layout.screenX(it.x) } ?: cx
                    art.drawSparrow(canvas, cx + 2f * unit, cy + 4f * unit, unit * 0.82f, firstX >= cx, color, headAlpha)
                }
                is TapNote -> art.drawTap(canvas, cx, cy, unit, color, headAlpha, late)
            }
            if (!late) drawRing(canvas, cx, cy, r * scale * 1.08f, layout.size(0.010), color, alpha * 0.2f, 360f)
        } else {
            drawStar(canvas, cx, cy, r * scale, color, headAlpha)
        }
        if (!late) {
            // 進度環：出現時 0，到判定時間剛好畫滿（design〈節奏點從出現到消失〉）
            val progress = note.approachProgress(game.sweep, now, game.tPre).toFloat()
            drawRing(canvas, cx, cy, r * scale * 1.08f, layout.size(0.010), color, alpha, 360f * progress)
        }
    }

    /** 程式畫的星點：外面一圈柔光、主體、亮的中心（主題圖片還沒有） */
    private fun drawStar(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, alpha: Float) {
        fill.color = withAlpha(color, 0.22f * alpha)
        canvas.drawCircle(cx, cy, r * 1.15f, fill)
        fill.color = withAlpha(color, 0.85f * alpha)
        canvas.drawCircle(cx, cy, r * 0.78f, fill)
        fill.color = withAlpha(theme.HUD, 0.9f * alpha)
        canvas.drawCircle(cx, cy, r * 0.28f, fill)
    }

    private fun drawRing(canvas: Canvas, cx: Float, cy: Float, radius: Float, width: Float, color: Int, alpha: Float, sweepAngle: Float) {
        if (sweepAngle == 0f) return
        stroke.strokeWidth = width
        stroke.color = withAlpha(color, alpha)
        arc.set(cx - radius, cy - radius, cx + radius, cy + radius)
        canvas.drawArc(arc, -90f, sweepAngle, false, stroke)
    }

    /** 畫線按下後：線頭變成跟隨記號，沿著「判定線和這條線的交點」走 */
    private fun drawFollower(canvas: Canvas, layout: PlayLayout, scene: PlayScene, note: LineNote, now: Double, r: Float) {
        val sweep = scene.game.sweep
        var ax = note.x
        var at = note.t.toDouble()
        var x = note.x
        for (point in note.points) {
            if (now <= point.t) {
                val f = ((now - at) / (point.t - at)).coerceIn(0.0, 1.0)
                x = ax + (point.x - ax) * f
                break
            }
            ax = point.x
            at = point.t.toDouble()
            x = point.x
        }
        val t = now.coerceIn(note.t.toDouble(), note.endMs.toDouble())
        val cx = layout.screenX(x)
        val cy = layout.screenY(sweep.yAt(t))
        if (snow) {
            val nx = note.points.firstOrNull { now <= it.t }?.let { layout.screenX(it.x) } ?: cx
            val unit = r / SnowArt.NOTE_UNITS
            art.drawSparrow(canvas, cx + 2f * unit, cy + 4f * unit, unit * 0.82f, nx >= cx, theme.LINE, 1f)
            drawRing(canvas, cx, cy, r * 1.08f, layout.size(0.010), theme.LINE, 0.9f, 360f)
            return
        }
        fill.color = withAlpha(theme.LINE, 0.35f)
        canvas.drawCircle(cx, cy, r * 0.9f, fill)
        drawRing(canvas, cx, cy, r * 0.9f, layout.size(0.010), theme.HUD, 0.9f, 360f)
    }

    private fun drawEffect(canvas: Canvas, layout: PlayLayout, effect: PlayGame.Effect, now: Double) {
        val age = (now - effect.bornMs).coerceAtLeast(0.0)
        val cx = layout.screenX(effect.x)
        val cy = layout.screenY(effect.y)
        val r = layout.size(Geometry.NOTE_RADIUS)
        val color = theme.gradeColor(effect.grade)
        if (effect.fadeRadius > 0 && age < MISS_FADE_MS) {
            fill.color = withAlpha(theme.MISS, 0.7f * (1f - (age / MISS_FADE_MS).toFloat()))
            canvas.drawCircle(cx, cy, layout.size(effect.fadeRadius), fill)
        }
        if (effect.burst && age < BURST_MS && snow) {
            val p = (age / BURST_MS).toFloat()
            art.drawBurst(canvas, cx, cy, r, if (effect.small) 0.6f else 1f, p, effect.grade == Grade.PERFECT)
        } else if (effect.burst && age < BURST_MS) {
            // 爆開：一個擴散圈加 8 顆小星（每組粒子上限 15，D-24）
            val p = (age / BURST_MS).toFloat()
            val size = if (effect.small) 0.6f else 1f
            drawRing(canvas, cx, cy, r * size * (0.9f + 0.9f * p), layout.size(0.008), color, 0.8f * (1f - p), 360f)
            fill.color = withAlpha(color, 1f - p)
            for (i in 0 until PARTICLES) {
                val angle = (i * 2 * Math.PI / PARTICLES) + 0.4
                val d = r * size * (0.6f + 1.4f * p)
                canvas.drawCircle(cx + (cos(angle) * d).toFloat(), cy + (sin(angle) * d).toFloat(), r * 0.09f * size * (1f - p), fill)
            }
        }
        if (effect.showText && age < TEXT_MS) {
            val p = (age / TEXT_MS).toFloat()
            val alpha = if (p < 0.7f) 1f else (1f - p) / 0.3f
            val size = layout.size(if (effect.small) 0.032 else 0.046)
            val x = cx.coerceIn(layout.left + size * 2.5f, layout.left + layout.width - size * 2.5f)
            val y = (cy - r * 1.35f - layout.size(0.02) * p).coerceAtLeast(layout.top + layout.size(Geometry.TOP_BAND) + size)
            drawOutlined(canvas, theme.gradeText(effect.grade), x, y, size, color, alpha, if (effect.grade == Grade.MISS) false else true)
        }
    }

    private fun drawCountdown(canvas: Canvas, layout: PlayLayout, scene: PlayScene, now: Double) {
        val n = ResumeRule.countdownAt(now, scene.frame.countdownEndMs, scene.game.beatMs)
        if (n <= 0) return
        val size = layout.size(0.22)
        digits[0] = '0' + n
        drawOutlinedChars(canvas, digits, 1, layout.left + layout.width / 2f, layout.top + layout.height * 0.5f + size * 0.35f, size, theme.HUD, 0.9f)
    }

    private fun drawHud(canvas: Canvas, layout: PlayLayout, scene: PlayScene) {
        val frame = scene.frame
        val cx = layout.left + layout.width / 2f
        // 連擊：上方中間，2 以上才顯示
        if (frame.combo >= 2) {
            val count = writeDigits(frame.combo.toLong(), 0)
            drawOutlinedChars(canvas, digits, count, cx, layout.top + layout.size(0.068), layout.size(0.06), theme.HUD, 1f)
            drawOutlined(canvas, "COMBO", cx, layout.top + layout.size(0.103), layout.size(0.024), theme.SUBTLE, 1f, false)
        }
        // 分數：右上，7 位數補 0，每一位放在固定寬度的格子
        val scoreSize = layout.size(SCORE_SIZE)
        text.textSize = scoreSize
        val cell = digitCell
        val right = layout.left + layout.width - layout.size(0.04)
        val count = writeDigits(frame.score, 7)
        text.color = theme.HUD
        for (i in 0 until count) {
            val x = right - (count - i - 0.5f) * cell
            canvas.drawText(digits, i, 1, x, layout.top + layout.size(0.075), text)
        }
        // 歌名－歌手：左下；難度：右下
        val small = layout.size(0.032)
        useSystemFont()
        text.textSize = small
        text.color = theme.SUBTLE
        val baseline = layout.top + layout.size(0.955)
        val title = fitTitle(scene, layout, small)
        text.textAlign = Paint.Align.LEFT
        canvas.drawText(title, layout.left + layout.size(0.04), baseline, text)
        text.textAlign = Paint.Align.RIGHT
        canvas.drawText(scene.difficultyLabel, right, baseline, text)
        text.textAlign = Paint.Align.CENTER
        useScoreFont()
    }

    private fun fitTitle(scene: PlayScene, layout: PlayLayout, size: Float): String {
        val source = if (scene.silent) String.format(Locale.ROOT, scene.silentTitleFormat, scene.title) else scene.title
        if (source == titleSource) return titleShown
        titleSource = source
        text.textSize = size
        val max = layout.width * 0.6f
        var shown = source
        if (text.measureText(shown) > max) {
            while (shown.isNotEmpty() && text.measureText("$shown…") > max) shown = shown.dropLast(1)
            shown += "…"
        }
        titleShown = shown
        return shown
    }

    private fun drawStats(canvas: Canvas, layout: PlayLayout, scene: PlayScene) {
        val lines = scene.stats
        if (lines.isEmpty()) return
        val size = layout.size(0.02)
        useSystemFont()
        outline.textSize = size
        outline.strokeWidth = size * 0.25f
        outline.textAlign = Paint.Align.LEFT
        text.textSize = size
        text.color = theme.HUD
        text.textAlign = Paint.Align.LEFT
        val x = layout.left + layout.size(0.17)
        var y = layout.top + layout.size(0.03)
        for (line in lines) {
            canvas.drawText(line, x, y, outline)
            canvas.drawText(line, x, y, text)
            y += size * 1.25f
        }
        text.textAlign = Paint.Align.CENTER
        outline.textAlign = Paint.Align.CENTER
        useScoreFont()
    }

    /** 判定文字、連擊：外面描一圈背景主色（design-style〈判定文字加描邊〉，不用 BlurMaskFilter） */
    private fun drawOutlined(canvas: Canvas, value: String, x: Float, y: Float, size: Float, color: Int, alpha: Float, bold: Boolean) {
        text.textSize = size
        text.isFakeBoldText = bold
        outline.textSize = size
        outline.strokeWidth = size * 0.16f
        outline.alpha = (255 * alpha).toInt()
        canvas.drawText(value, x, y, outline)
        text.color = withAlpha(color, alpha)
        canvas.drawText(value, x, y, text)
        text.isFakeBoldText = false
        outline.alpha = 255
    }

    private fun drawOutlinedChars(canvas: Canvas, chars: CharArray, count: Int, x: Float, y: Float, size: Float, color: Int, alpha: Float) {
        text.textSize = size
        outline.textSize = size
        outline.strokeWidth = size * 0.12f
        outline.alpha = (255 * alpha).toInt()
        canvas.drawText(chars, 0, count, x, y, outline)
        text.color = withAlpha(color, alpha)
        canvas.drawText(chars, 0, count, x, y, text)
        outline.alpha = 255
    }

    /** 數字寫進 [digits]，不足 [minDigits] 位前面補 0；回傳位數 */
    private fun writeDigits(value: Long, minDigits: Int): Int {
        var v = value.coerceAtLeast(0)
        var count = 0
        do {
            digits[15 - count] = '0' + (v % 10).toInt()
            v /= 10
            count++
        } while (v > 0 || count < minDigits)
        System.arraycopy(digits, 16 - count, digits, 0, count)
        return count
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = ((color ushr 24) * alpha.coerceIn(0f, 1f)).toInt()
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    private fun lowerBound(sorted: LongArray, value: Double): Int {
        var low = 0
        var high = sorted.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (sorted[mid] < value) low = mid + 1 else high = mid
        }
        return low
    }

    private fun upperBound(sorted: LongArray, value: Double): Int {
        var low = 0
        var high = sorted.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (sorted[mid] <= value) low = mid + 1 else high = mid
        }
        return low
    }

    private companion object {
        const val APPEAR_FADE_MS = 150.0
        const val MISS_FADE_MS = 200.0
        const val BURST_MS = 350.0
        const val TEXT_MS = 500.0
        const val PARTICLES = 8
        const val SCORE_SIZE = 0.062
        val WEIGHT_SETTINGS = "'wght' ${AppTheme.FONT_WEIGHT}"
    }
}
