package com.ruru.rubato.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseIn
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.ruru.rubato.core.Rank
import com.ruru.rubato.play.AppTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

class RankReveal(done: Boolean) {
    private val end = if (done) 1f else 0f
    val sweep = Animatable(end)
    val landing = Animatable(end)
    val ring = Animatable(end)
    val count = Animatable(end)

    suspend fun play(onLanded: () -> Unit) = coroutineScope {
        sweep.animateTo(1f, tween(SWEEP_MS, easing = EaseIn))
        onLanded()
        launch { landing.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow)) }
        launch { ring.animateTo(1f, tween(RING_MS, easing = EaseOut)) }
        launch { count.animateTo(1f, tween(COUNT_MS, easing = EaseOut)) }
    }

    private companion object {
        const val SWEEP_MS = 420
        const val RING_MS = 500
        const val COUNT_MS = 900
    }
}

@Composable
fun rememberRankReveal(): RankReveal {
    var landed by rememberSaveable { mutableStateOf(false) }
    val reveal = remember { RankReveal(landed) }
    LaunchedEffect(reveal) {
        if (landed) return@LaunchedEffect
        reveal.play {
            landed = true
            UiSound.result()
        }
    }
    return reveal
}

/** S7 的評級：判定線從上往下掃到 [LINE_AT]，評級落在線上（D-28） */
@Composable
fun RankStage(rank: Rank, reveal: RankReveal, modifier: Modifier = Modifier) {
    val theme = AppTheme.colors
    val font = AppTheme.fontFamily
    val measurer = rememberTextMeasurer()
    val label = rankLabel(rank)
    val accent = Color(theme.accent)
    val judgeLine = Color(theme.judgeLine)
    Box(modifier.semantics { contentDescription = label }) {
        Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)) {
            val y = size.height * (FROM + (LINE_AT - FROM) * reveal.sweep.value)
            val glow = 26.dp.toPx()
            drawRect(
                Brush.verticalGradient(listOf(judgeLine.copy(alpha = 0f), judgeLine.copy(alpha = 0.3f), judgeLine.copy(alpha = 0f)), y - glow / 2, y + glow / 2),
                Offset(0f, y - glow / 2),
                Size(size.width, glow),
            )
            val thick = 3.dp.toPx()
            drawRect(judgeLine, Offset(0f, y - thick / 2), Size(size.width, thick))
            drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.3f to Color.Black, 0.7f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
        }
        Canvas(Modifier.fillMaxSize()) {
            val line = size.height * LINE_AT
            val glyph = minOf(size.height * 0.82f, size.width * 0.62f)
            val middle = Offset(size.width / 2, line - glyph * 0.36f)
            if (reveal.ring.value > 0f && reveal.ring.value < 1f) {
                val stroke = 3.dp.toPx()
                val widest = minOf(size.height - middle.y, middle.y) - stroke
                drawCircle(accent.copy(alpha = 0.7f * (1f - reveal.ring.value)), widest * (0.45f + 0.55f * reveal.ring.value), middle, style = Stroke(stroke))
            }
            if (reveal.sweep.value < 1f) return@Canvas
            val text = measurer.measure(
                label,
                TextStyle(
                    color = accent,
                    fontFamily = font,
                    fontSize = glyph.toSp(),
                    shadow = Shadow(accent.copy(alpha = if (theme.bright) 0.25f else 0.5f), blurRadius = 18.dp.toPx()),
                ),
            )
            val landed = reveal.landing.value
            scale(1.18f - 0.18f * landed, Offset(size.width / 2, line)) {
                drawText(text, alpha = landed.coerceIn(0f, 1f), topLeft = Offset((size.width - text.size.width) / 2, line - text.firstBaseline))
            }
        }
    }
}

private const val FROM = 0.04f
private const val LINE_AT = 0.84f
