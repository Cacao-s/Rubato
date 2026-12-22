package com.ruru.rubato.settings

import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.core.touch.MAX_TOUCH_POINTS
import com.ruru.rubato.core.touch.TouchTestSession

private class TouchPoint(val label: Int, val x: Float, val y: Float)

/**
 * 一個 `MotionEvent` 裡「還按著」的手指：[MotionEvent.ACTION_UP]、`POINTER_UP` 那一根這次事件裡還在，
 * 但已經離開，不算；`CANCEL` 全部算離開。
 */
private fun MotionEvent.fingersDown(): List<Int> {
    val lifted = when (actionMasked) {
        MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> actionIndex
        MotionEvent.ACTION_CANCEL -> return emptyList()
        else -> -1
    }
    return (0 until pointerCount).filter { it != lifted }
}

/** S11 觸控測試（D-67、design S11）：手指一根一根放上來，記下這支手機最多偵測到幾根 */
@Composable
fun TouchTestScreen(state: SettingsState, onDone: () -> Unit) {
    val session = remember { TouchTestSession() }
    val previous = remember { state.touchMax }
    var current by remember { mutableIntStateOf(0) }
    var max by remember { mutableIntStateOf(0) }
    var points by remember { mutableStateOf(emptyList<TouchPoint>()) }
    val labels = remember { HashMap<Int, Int>() }
    var finished by remember { mutableStateOf(false) }

    fun sync() {
        current = session.current
        max = session.max
        finished = session.finished
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
        com.ruru.rubato.ui.PageHeader(stringResource(R.string.touch_title), onDone)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.touch_instruction), Modifier.weight(1f))
            Text(stringResource(R.string.touch_this_max, max), color = MaterialTheme.colorScheme.primary)
        }
        Text(
            stringResource(R.string.touch_no_swipe),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp)) {
            TouchSurface(Modifier.fillMaxSize()) { event ->
                if (session.finished) return@TouchSurface
                val down = event.fingersDown()
                val ids = down.map { event.getPointerId(it) }
                labels.keys.retainAll(ids.toSet())
                for (id in ids) if (id !in labels) labels[id] = (1..MAX_TOUCH_POINTS + 10).first { it !in labels.values }
                points = down.map { TouchPoint(labels.getValue(event.getPointerId(it)), event.getX(it), event.getY(it)) }
                session.onPointerCount(down.size)
                sync()
            }
            val ring = MaterialTheme.colorScheme.primary
            Canvas(Modifier.fillMaxSize()) {
                val paint = android.graphics.Paint().apply {
                    color = android.graphics.Color.WHITE
                    textSize = 28.dp.toPx()
                    textAlign = android.graphics.Paint.Align.CENTER
                    isAntiAlias = true
                }
                for (p in points) {
                    drawCircle(ring.copy(alpha = 0.25f), radius = 44.dp.toPx(), center = Offset(p.x, p.y))
                    drawCircle(ring, radius = 44.dp.toPx(), center = Offset(p.x, p.y), style = Stroke(3.dp.toPx()))
                    drawContext.canvas.nativeCanvas.drawText(p.label.toString(), p.x, p.y + paint.textSize / 3, paint)
                }
            }
        }
        val previousText = previous?.let { stringResource(R.string.touch_previous, it) } ?: stringResource(R.string.touch_none)
        Text(
            stringResource(R.string.touch_status, current) + " · " + previousText + " · " + stringResource(R.string.touch_rubato_max, MAX_TOUCH_POINTS),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (finished) {
            Text(
                if (max >= MAX_TOUCH_POINTS) {
                    stringResource(R.string.touch_result_all)
                } else {
                    stringResource(R.string.touch_result_some, max)
                },
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            ) {
                OutlinedButton(onClick = {
                    session.reset()
                    labels.clear()
                    points = emptyList()
                    sync()
                }) { Text(stringResource(R.string.touch_retry)) }
                Button(onClick = {
                    state.saveTouchMax(session.max)
                    onDone()
                }) { Text(stringResource(R.string.touch_done)) }
            }
        }
    }
}
