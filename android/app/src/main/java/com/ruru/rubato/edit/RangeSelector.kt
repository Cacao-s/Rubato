package com.ruru.rubato.edit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.create.RangePreview
import com.ruru.rubato.create.SongPreview
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.ui.OutlinedButton
import com.ruru.rubato.ui.TextButton
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * 範圍控制（design S3 選範圍、S31 改範圍共用）：整首的波形、兩個可以拖的把手（吸到整秒）、開始和結束各一組「－」「＋」（每次 1 秒）。
 * 試聽和「最短 10 秒、最長 5 分鐘」的提示由用的畫面接，這裡只回報 [onChange]。
 *
 * 把手常常停在螢幕左右邊緣（開始在 0:00、結束在整首結尾），那裡是系統的返回手勢範圍：
 * 時間軸左右各留 [HANDLE_SLOP] 給手指，兩個把手各自排除系統手勢（寬 2×[HANDLE_SLOP]、高同時間軸），把手以外照樣可以從邊緣返回。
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
    val slop = with(LocalDensity.current) { HANDLE_SLOP.toPx() }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(56.dp)) {
            val track = RangeTrack(constraints.maxWidth.toFloat(), slop)
            Canvas(
                Modifier
                    .matchParentSize()
                    .pointerInput(enabled, track) {
                        if (!enabled) return@pointerInput
                        awaitPointerEventScope {
                            var dragging: Handle? = null
                            while (true) {
                                val event = awaitPointerEvent()
                                val pointer = event.changes.firstOrNull() ?: continue
                                val ms = track.msAt(pointer.position.x, currentMax)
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
                val h = size.height
                val left = track.left
                val w = track.width
                drawRect(Color(AppTheme.BG_BOTTOM), Offset(left, 0f), Size(w, h))
                if (waveform != null) {
                    val bar = w / waveform.size
                    for (i in waveform.indices) {
                        val half = waveform[i] * h * 0.45f
                        drawRect(Color(AppTheme.SUBTLE).copy(alpha = 0.55f), Offset(left + i * bar, h / 2 - half), Size(bar, half * 2 + 1f))
                    }
                }
                val x1 = track.xOf(startMs, maxMs)
                val x2 = track.xOf(endMs, maxMs)
                drawRect(Color(AppTheme.ACCENT).copy(alpha = 0.18f), Offset(x1, 0f), Size((x2 - x1).coerceAtLeast(0f), h))
                for (x in listOf(x1, x2)) {
                    drawLine(Color(AppTheme.ACCENT), Offset(x, 0f), Offset(x, h), 4f)
                    drawCircle(Color(AppTheme.ACCENT), 7f, Offset(x, h / 2))
                }
            }
            if (enabled) {
                for (ms in listOf(startMs, endMs)) {
                    Box(
                        Modifier
                            .offset { IntOffset((track.xOf(ms, maxMs) - slop).roundToInt(), 0) }
                            .width(HANDLE_SLOP * 2)
                            .fillMaxHeight()
                            .systemGestureExclusion(),
                    )
                }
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

/** 「從開始聽」「聽結束前 5 秒」；播放中是「停止」，寬度一樣，手指下的東西才不會跑 */
@Composable
fun ListenButton(which: RangePreview, preview: SongPreview, enabled: Boolean = true, onClick: () -> Unit) {
    val playing = preview.previewing == which
    OutlinedButton(onClick = onClick, enabled = enabled && preview.canPreview) {
        Box(contentAlignment = Alignment.Center) {
            for ((label, shown) in listOf(R.string.s31_preview_stop to playing, which.label to !playing)) {
                Text(stringResource(label), if (shown) Modifier else Modifier.alpha(0f).clearAndSetSemantics { }, maxLines = 1)
            }
        }
    }
}

private val RangePreview.label: Int
    get() = when (this) {
        RangePreview.START -> R.string.s31_preview_start
        RangePreview.END -> R.string.s31_preview_end
    }

@Composable
fun WaveformStatus(preview: SongPreview) {
    val text = preview.progress?.let { stringResource(R.string.s31_reading_song, (it * 100).toInt()) } ?: if (preview.unreadable) stringResource(R.string.s31_no_wave) else return
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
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

/** 時間軸左右各留給手指的寬度：把手停在 0:00 或結尾時，手指按在把手上也還在範圍控制裡，不會落到螢幕邊緣的返回手勢 */
private val HANDLE_SLOP = 24.dp

/**
 * 範圍控制的時間軸：整個寬 [totalWidth]，左右各留 [inset] 給手指（按在留白裡算時間軸的頭、尾），中間才是 0～整首。
 */
internal data class RangeTrack(val totalWidth: Float, val inset: Float) {
    val left: Float = inset.coerceIn(0f, totalWidth / 2)
    val width: Float = (totalWidth - 2 * left).coerceAtLeast(1f)

    /** 歌的時間在時間軸上的 x */
    fun xOf(ms: Long, maxMs: Long): Float = left + ms.toFloat() / maxMs.coerceAtLeast(1) * width

    /** 手指的 x 換成歌的時間，吸到整秒 */
    fun msAt(x: Float, maxMs: Long): Long =
        (((x - left) / width).coerceIn(0f, 1f) * maxMs / STEP_MS).roundToLong() * STEP_MS
}
