package com.ruru.rubato.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.play.SnowArt
import com.ruru.rubato.play.ThemeArt
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.ruru.rubato.ui.PageHeader

private enum class Sample { TAP, HOLD, LINE }

/**
 * S15 玩法說明（UQ-04）：一頁圖解。圖示和遊玩畫面一致：判定線上下掃，
 * 長按的長條順著掃的方向是直的，畫線是斜的連線。全部用程式畫，不用圖片。
 * [confirmLabel] 在 S9 進來是「知道了」，第一次玩從 S14 進來是「知道了，開始」。
 */
@Composable
fun HowToPlayScreen(confirmLabel: String, onConfirm: () -> Unit, onBack: (() -> Unit)?) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
        PageHeader(stringResource(R.string.how_to_title), onBack)
        ScrollHintColumn(Modifier.weight(1f)) {
            Text(stringResource(R.string.how_to_judge_line), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                SampleColumn(Sample.TAP, R.string.how_to_tap_title, R.string.how_to_tap_body, Modifier.weight(1f))
                SampleColumn(Sample.HOLD, R.string.how_to_hold_title, R.string.how_to_hold_body, Modifier.weight(1f))
                SampleColumn(Sample.LINE, R.string.how_to_line_title, R.string.how_to_line_body, Modifier.weight(1f))
            }
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.how_to_miss), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            Button(onClick = onConfirm) { Text(confirmLabel) }
        }
    }
}

@Composable
private fun SampleColumn(sample: Sample, titleRes: Int, bodyRes: Int, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(titleRes), style = MaterialTheme.typography.titleMedium)
        Canvas(Modifier.fillMaxWidth().height(60.dp).padding(vertical = 4.dp)) { drawSample(sample) }
        Text(stringResource(bodyRes), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
    }
}

private fun DrawScope.drawSample(sample: Sample) {
    val w = size.width
    val h = size.height
    drawRect(Color(AppTheme.BG_TOP))
    val judgeY = h * 0.22f
    val r = h * 0.075f
    drawRect(Color(AppTheme.JUDGE_LINE).copy(alpha = 0.18f), Offset(0f, judgeY - r * 0.9f), androidx.compose.ui.geometry.Size(w, r * 1.8f))
    drawRect(Color(AppTheme.JUDGE_LINE), Offset(0f, judgeY - r * 0.18f), androidx.compose.ui.geometry.Size(w, r * 0.36f))
    drawArrowDown(w * 0.92f, judgeY - r * 1.9f, r * 0.9f)
    if (AppTheme.colors.art == ThemeArt.FIRST_SNOW) {
        drawSnowSample(sample, w, h, judgeY, r)
        return
    }
    when (sample) {
        Sample.TAP -> drawStar(w * 0.5f, judgeY, r, Color(AppTheme.TAP))
        Sample.HOLD -> {
            val half = r * 0.55f
            drawRect(Color(AppTheme.HOLD).copy(alpha = 0.55f), Offset(w * 0.5f - half, judgeY), androidx.compose.ui.geometry.Size(half * 2, h * 0.62f))
            drawRect(Color(AppTheme.HOLD), Offset(w * 0.5f - half * 0.3f, judgeY), androidx.compose.ui.geometry.Size(half * 0.6f, h * 0.62f))
            drawStar(w * 0.5f, judgeY, r, Color(AppTheme.HOLD))
        }
        Sample.LINE -> {
            val points = listOf(Offset(w * 0.3f, judgeY), Offset(w * 0.52f, h * 0.5f), Offset(w * 0.72f, h * 0.84f))
            for (i in 1 until points.size) {
                drawLine(Color(AppTheme.LINE).copy(alpha = 0.55f), points[i - 1], points[i], strokeWidth = r * 1.1f, cap = StrokeCap.Round)
                drawLine(Color(AppTheme.LINE), points[i - 1], points[i], strokeWidth = r * 0.3f, cap = StrokeCap.Round)
            }
            for (i in 1 until points.size) drawCircle(Color(AppTheme.LINE), r * 0.4f, points[i])
            drawStar(points[0].x, points[0].y, r, Color(AppTheme.LINE))
        }
    }
}

private val snowArt = SnowArt()

private fun DrawScope.drawSnowSample(sample: Sample, w: Float, h: Float, judgeY: Float, r: Float) {
    val unit = r / SnowArt.NOTE_UNITS
    snowArt.useUnit(unit)
    drawIntoCanvas { canvas ->
        val c = canvas.nativeCanvas
        when (sample) {
            Sample.TAP -> snowArt.drawTap(c, w * 0.5f, judgeY, unit, AppTheme.TAP, 1f, false)
            Sample.HOLD -> {
                snowArt.drawHoldBar(c, w * 0.5f, r * 1.15f, judgeY, judgeY + h * 0.62f, AppTheme.HOLD, 1f, false)
                snowArt.drawHoldHead(c, w * 0.5f, judgeY, unit, AppTheme.HOLD, 1f, false)
            }
            Sample.LINE -> {
                val xs = floatArrayOf(w * 0.3f, w * 0.52f, w * 0.72f)
                val ys = floatArrayOf(judgeY, h * 0.5f, h * 0.84f)
                for (i in 1 until xs.size) snowArt.drawLineSegment(c, xs[i - 1], ys[i - 1], xs[i], ys[i], AppTheme.LINE, 1f)
                for (i in 1 until xs.size) snowArt.drawSparrow(c, xs[i], ys[i] - 8f * unit, unit * 0.42f, true, AppTheme.LINE, 1f)
                snowArt.drawSparrow(c, xs[0] + 2f * unit, ys[0] + 4f * unit, unit * 0.82f, true, AppTheme.LINE, 1f)
            }
        }
    }
}

private fun DrawScope.drawStar(cx: Float, cy: Float, r: Float, color: Color) {
    drawCircle(color.copy(alpha = 0.3f), r * 1.15f, Offset(cx, cy))
    drawCircle(color, r * 0.78f, Offset(cx, cy))
    drawCircle(Color.White, r * 0.28f, Offset(cx, cy))
}

private fun DrawScope.drawArrowDown(cx: Float, cy: Float, size: Float) {
    val color = Color(AppTheme.JUDGE_LINE)
    drawLine(color, Offset(cx - size, cy - size * 0.5f), Offset(cx, cy + size * 0.5f), strokeWidth = size * 0.3f, cap = StrokeCap.Round)
    drawLine(color, Offset(cx + size, cy - size * 0.5f), Offset(cx, cy + size * 0.5f), strokeWidth = size * 0.3f, cap = StrokeCap.Round)
}
