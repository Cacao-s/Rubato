package com.ruru.rubato.edit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.play.StarTrailTheme
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 範圍控制（design S3 選範圍、S31 改範圍共用）：整首的波形、兩個可以拖的把手（吸到整秒）、開始和結束各一組「－」「＋」（每次 1 秒）。
 * 試聽和「最短 10 秒、最長 5 分鐘」的提示由用的畫面接，這裡只回報 [onChange]。
 *
 * @param maxMs 時間軸的總長（整首的長度）
 * @param waveform 整首的峰值（0～1）；還沒讀完是 null
 */
@Composable
fun RangeSelector(
    maxMs: Long,
    startMs: Long,
    endMs: Long,
    waveform: FloatArray?,
    enabled: Boolean,
    onChange: (startMs: Long, endMs: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentStart by rememberUpdatedState(startMs)
    val currentEnd by rememberUpdatedState(endMs)
    val currentMax by rememberUpdatedState(maxMs)
    val change by rememberUpdatedState(onChange)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    awaitPointerEventScope {
                        var dragging: Handle? = null
                        while (true) {
                            val event = awaitPointerEvent()
                            val pointer = event.changes.firstOrNull() ?: continue
                            val ms = positionToMs(pointer.position.x, size.width.toFloat(), currentMax)
                            if (pointer.pressed && !pointer.previousPressed) {
                                dragging = if (abs(ms - currentStart) <= abs(ms - currentEnd)) Handle.START else Handle.END
                            }
                            if (pointer.pressed) {
                                when (dragging) {
                                    Handle.START -> change(ms.coerceIn(0, currentEnd - STEP_MS), currentEnd)
                                    Handle.END -> change(currentStart, ms.coerceIn(currentStart + STEP_MS, currentMax))
                                    null -> Unit
                                }
                                pointer.consume()
                            } else {
                                dragging = null
                            }
                        }
                    }
                },
        ) {
            val w = size.width
            val h = size.height
            drawRect(Color(StarTrailTheme.BG_BOTTOM))
            if (waveform != null) {
                val bar = w / waveform.size
                for (i in waveform.indices) {
                    val half = waveform[i] * h * 0.45f
                    drawRect(Color(StarTrailTheme.SUBTLE).copy(alpha = 0.55f), Offset(i * bar, h / 2 - half), Size(bar, half * 2 + 1f))
                }
            }
            val span = maxMs.coerceAtLeast(1).toFloat()
            val x1 = startMs / span * w
            val x2 = endMs / span * w
            drawRect(Color(StarTrailTheme.ACCENT).copy(alpha = 0.18f), Offset(x1, 0f), Size((x2 - x1).coerceAtLeast(0f), h))
            for (x in listOf(x1, x2)) {
                drawLine(Color(StarTrailTheme.ACCENT), Offset(x, 0f), Offset(x, h), 4f)
                drawCircle(Color(StarTrailTheme.ACCENT), 7f, Offset(x, h / 2))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Stepper(
                label = stringResource(R.string.s31_start),
                value = startMs,
                enabled = enabled,
                onMinus = { change((startMs - STEP_MS).coerceAtLeast(0), endMs) },
                onPlus = { change((startMs + STEP_MS).coerceAtMost(endMs - STEP_MS), endMs) },
            )
            Stepper(
                label = stringResource(R.string.s31_end),
                value = endMs,
                enabled = enabled,
                onMinus = { change(startMs, (endMs - STEP_MS).coerceAtLeast(startMs + STEP_MS)) },
                onPlus = { change(startMs, (endMs + STEP_MS).coerceAtMost(maxMs)) },
            )
            Text(
                stringResource(R.string.s31_length, minuteSecond(endMs - startMs)),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Stepper(label: String, value: Long, enabled: Boolean, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onMinus, enabled = enabled) { Text(stringResource(R.string.s31_minus)) }
        Text(minuteSecond(value))
        TextButton(onClick = onPlus, enabled = enabled) { Text(stringResource(R.string.s31_plus)) }
    }
}

private enum class Handle { START, END }

private const val STEP_MS = 1000L

/** 手指的 x 換成歌的時間，吸到整秒 */
internal fun positionToMs(x: Float, width: Float, maxMs: Long): Long =
    ((x / width).coerceIn(0f, 1f) * maxMs / STEP_MS).roundToLong() * STEP_MS
