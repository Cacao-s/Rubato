package com.ruru.rubato.edit

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.ruru.rubato.core.edit.RangePlan
import com.ruru.rubato.core.edit.RangeRules
import com.ruru.rubato.core.edit.SnapDivision
import com.ruru.rubato.play.PlayLayout
import com.ruru.rubato.play.StarTrailTheme
import kotlinx.coroutines.isActive
import kotlin.math.roundToLong

/** S8 修改關卡：上方工具列、左欄模式、中間遊玩區（一趟一頁）、右欄、下方時間軸；S30、S31、S32、S33 疊在上面 */
@Composable
fun EditorScreen(c: EditorController) {
    LaunchedEffect(c) {
        while (isActive) androidx.compose.runtime.withFrameNanos { c.tick() }
    }
    BackHandler { c.requestExit() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(c::reassignSong) }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBar(c)
            if (c.songState == SongState.Missing) MissingBanner { picker.launch(arrayOf("audio/*")) }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                LeftColumn(c)
                Box(Modifier.weight(1f).fillMaxSize()) { PlayArea(c) }
                RightColumn(c)
            }
            Timeline(c)
        }
        when (c.panel) {
            EditPanel.DENSITY -> Box(Modifier.align(Alignment.BottomCenter)) { DensityPanel(c) }
            EditPanel.RANGE -> Box(Modifier.align(Alignment.BottomCenter)) { RangePanel(c) { picker.launch(arrayOf("audio/*")) } }
            EditPanel.NONE -> Unit
        }
        if (c.pendingDraft != null) DraftDialog(c)
        if (c.showExitDialog) ExitDialog(c)
    }
}

@Composable
private fun TopBar(c: EditorController) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TextButton(onClick = { c.requestExit() }) { Text("←") }
        val delta = c.difficultyDelta
        val deltaText = if (delta >= 0) "+$delta" else "$delta"
        Text("${c.displayTitle}   難度 ${c.state.difficulty}（$deltaText）", maxLines = 1, modifier = Modifier.weight(1f))
        TextButton(onClick = { c.undo() }, enabled = c.canUndo) { Text("復原") }
        TextButton(onClick = { c.redo() }, enabled = c.canRedo) { Text("重做") }
        TextButton(onClick = { c.openRange() }) { Text("範圍") }
        TextButton(onClick = { c.openDensity() }) { Text("整首") }
        Button(onClick = { c.save() }, enabled = c.canSave && c.isDirty) { Text("存檔") }
    }
}

@Composable
private fun MissingBanner(onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(StarTrailTheme.BG_BOTTOM)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("找不到這首歌的檔案，這次沒有聲音，照樣可以改。", Modifier.weight(1f))
        TextButton(onClick = onPick) { Text("重新指定") }
    }
}

@Composable
private fun LeftColumn(c: EditorController) {
    Column(Modifier.width(112.dp).padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("模式", color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilterChip(c.mode == EditMode.ADD, { c.mode = EditMode.ADD }, { Text("增加") })
        FilterChip(c.mode == EditMode.REMOVE, { c.mode = EditMode.REMOVE }, { Text("減少") })
        Spacer(Modifier.height(4.dp))
        if (c.mode == EditMode.ADD) {
            Text("點一下＝點擊\n按住＝長按\n按下就拖＝畫線", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text("點一下點或長條刪掉；點畫線任何地方整條刪掉", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RightColumn(c: EditorController) {
    Column(
        Modifier.width(132.dp).padding(horizontal = 6.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("吸附", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (option in listOf(SnapDivision.HALF, SnapDivision.QUARTER)) {
                FilterChip(c.snap == option, { c.snap = option }, { Text(option.label) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (option in listOf(SnapDivision.THIRD, SnapDivision.OFF)) {
                FilterChip(c.snap == option, { c.snap = option }, { Text(option.label) })
            }
        }
        Text("速度", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((value, label) in listOf(1f to "1×", 0.75f to "0.75×", 0.5f to "0.5×")) {
                FilterChip(c.speed == value, { c.changeSpeed(value) }, { Text(label) })
            }
        }
        OutlinedButton(onClick = { c.requestTrial() }) { Text("▶ 試玩") }
        Text("點數", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("自動 ${c.state.autoCount}")
        Text("手動 ${c.state.manualCount}")
    }
}

@Composable
private fun PlayArea(c: EditorController) {
    val renderer = remember { EditorRenderer() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val layout = remember(size) { if (size.width > 0 && size.height > 0) PlayLayout.fit(size.width, size.height) else null }
    LaunchedEffect(layout) {
        layout?.let { c.viewHeightDp = it.height / density.density }
    }
    Canvas(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { size = it }
            .pointerInput(layout) {
                val l = layout ?: return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: continue
                        val x = l.playX(change.position.x)
                        val y = l.playY(change.position.y)
                        when (event.type) {
                            PointerEventType.Press -> c.touchDown(x, y)
                            PointerEventType.Move -> c.touchMove(x, y)
                            PointerEventType.Release -> c.touchUp()
                            else -> Unit
                        }
                        change.consume()
                    }
                }
            },
    ) {
        c.frameTick
        c.timeMs
        val l = layout ?: return@Canvas
        drawIntoCanvas { renderer.draw(it.nativeCanvas, l, c) }
    }
}

@Composable
private fun Timeline(c: EditorController) {
    val s = c.state
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            TextButton(onClick = { c.previousPass() }) { Text("◀趟") }
            TextButton(onClick = { c.togglePlay() }) { Text(if (c.playing) "❚❚" else "▶") }
            TextButton(onClick = { c.nextPass() }) { Text("趟▶") }
            TextButton(onClick = { c.stepBack() }) { Text("◀一格") }
            TextButton(onClick = { c.stepForward() }) { Text("一格▶") }
            Text("${EditorRenderer.clock(c.timeMs - s.rangeStartMs)} / ${EditorRenderer.clock(s.rangeEndMs - s.rangeStartMs)}")
            val song = c.songState
            if (song is SongState.Loading) Text("   讀取歌曲 ${(song.progress * 100).toInt()}%", color = MaterialTheme.colorScheme.primary)
        }
        val wave = c.waveform
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .pointerInput(s.rangeStartMs, s.rangeEndMs) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: continue
                            if (change.pressed) {
                                val f = (change.position.x / size.width).coerceIn(0f, 1f)
                                c.seekTo(s.rangeStartMs + ((s.rangeEndMs - s.rangeStartMs) * f).roundToLong())
                                change.consume()
                            }
                        }
                    }
                },
        ) {
            val w = size.width
            val h = size.height
            drawRect(Color(StarTrailTheme.BG_BOTTOM))
            if (wave != null) {
                val bar = w / wave.size
                for (i in wave.indices) {
                    val half = wave[i] * h * 0.25f
                    drawRect(Color(StarTrailTheme.SUBTLE).copy(alpha = 0.5f), Offset(i * bar, h * 0.3f - half), androidx.compose.ui.geometry.Size(bar, half * 2 + 1f))
                }
            }
            val span = (s.rangeEndMs - s.rangeStartMs).toFloat()
            for (note in s.playable) {
                val x = (note.t - s.rangeStartMs) / span * w
                drawLine(Color(StarTrailTheme.TAP), Offset(x, h * 0.62f), Offset(x, h * 0.95f), 1.5f)
            }
            val px = (c.timeMs - s.rangeStartMs) / span * w
            drawLine(Color(StarTrailTheme.ACCENT), Offset(px, 0f), Offset(px, h), 3f)
        }
    }
}

/** S30 整首加減面板（從下方升起） */
@Composable
private fun DensityPanel(c: EditorController) {
    val s = c.state
    var value by remember { mutableStateOf(s.chart.density.value.toFloat()) }
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceVariant, tonalElevation = 6.dp) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("整首加減", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { c.densityReset(); value = 1f }) { Text("重設為 1.0 倍") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { c.closePanel() }) { Text("完成") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("少")
                Slider(
                    value = value,
                    onValueChange = {
                        value = (it * 10).roundToLong() / 10f
                        c.densityChanged(value.toDouble())
                    },
                    onValueChangeFinished = { c.densityReleased() },
                    valueRange = 0.5f..2.0f,
                    steps = 14,
                    modifier = Modifier.weight(1f),
                )
                Text("多   目前 ${"%.1f".format(value)} 倍")
            }
            Text("自動產生的點  ${c.densityBeforeAuto} → ${s.autoCount}      你加的點  ${s.manualCount} 個（不受影響）")
            Text("難度  ${c.densityBeforeDifficulty} → ${s.difficulty}")
            if (c.densityMaxedOut) Text("能加的點都加上了", color = Color(StarTrailTheme.PERFECT))
            Text("拉桿只動自動產生的點；長按、畫線整條一起加減。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** S31 改範圍面板：開始、結束各一條滑桿加「－」「＋」（波形、試聽之後再做） */
@Composable
private fun RangePanel(c: EditorController, onPick: () -> Unit) {
    val plan = c.rangePlan
    val s = c.state
    val busy = c.extendProgress != null
    val maxEnd = c.songDurationLimit ?: maxOf(s.chart.analyzed.maxOfOrNull { it.endMs } ?: s.rangeEndMs, s.rangeEndMs)
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceVariant, tonalElevation = 6.dp) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("改範圍", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { c.closePanel() }) { Text("取消") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { c.applyRange() }, enabled = !busy && (plan is RangePlan.Immediate || plan is RangePlan.NeedAnalysis)) { Text("套用") }
            }
            RangeRow("開始", c.draftStartMs, 0, maxEnd, busy) { c.draftStartMs = it }
            RangeRow("結束", c.draftEndMs, 0, maxEnd, busy) { c.draftEndMs = it }
            Text("原本 ${EditorRenderer.clock(s.rangeStartMs)}～${EditorRenderer.clock(s.rangeEndMs)}")
            Text(RangeRules.describe(plan), color = MaterialTheme.colorScheme.primary)
            if (plan is RangePlan.NoMusic) TextButton(onClick = onPick) { Text("重新指定") }
            c.extendProgress?.let {
                Text("分析新段落 ${it.segment + 1} / ${it.total}")
                LinearProgressIndicator(progress = { it.fraction }, modifier = Modifier.fillMaxWidth())
            }
            c.rangeMessage?.let { Text(it, color = Color(StarTrailTheme.GOOD)) }
        }
    }
}

@Composable
private fun RangeRow(label: String, value: Long, min: Long, max: Long, disabled: Boolean, onChange: (Long) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$label ${EditorRenderer.clock(value)}", Modifier.width(120.dp))
        TextButton(onClick = { onChange((value - 1000).coerceIn(min, max)) }, enabled = !disabled) { Text("－") }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange((it / 1000).roundToLong() * 1000) },
            valueRange = min.toFloat()..max.toFloat(),
            enabled = !disabled,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { onChange((value + 1000).coerceIn(min, max)) }, enabled = !disabled) { Text("＋") }
    }
}

/** S32 離開修改 */
@Composable
private fun ExitDialog(c: EditorController) {
    AlertDialog(
        onDismissRequest = { c.dismissExitDialog() },
        title = { Text("這次的修改還沒存") },
        text = {
            Column {
                Text("存檔會直接蓋過原本的關卡，不留原版。")
                if (!c.canSave) Text("至少要有 1 個節奏點才能存檔", color = Color(StarTrailTheme.GOOD))
            }
        },
        confirmButton = { Button(onClick = { c.saveAndLeave() }, enabled = c.canSave) { Text("存檔並離開") } },
        dismissButton = {
            Row {
                TextButton(onClick = { c.discardAndLeave() }) { Text("不存，離開") }
                TextButton(onClick = { c.dismissExitDialog() }) { Text("取消") }
            }
        },
    )
}

/** S33 接著改 */
@Composable
private fun DraftDialog(c: EditorController) {
    val draft = c.pendingDraft ?: return
    val time = remember(draft) { java.text.SimpleDateFormat("M/d HH:mm", java.util.Locale.getDefault()).format(java.util.Date(draft.savedAtMs)) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text("上次改到一半還沒存（$time）") },
        text = { Text("要接著改嗎？") },
        confirmButton = { Button(onClick = { c.resumeDraft() }) { Text("接著改") } },
        dismissButton = { TextButton(onClick = { c.discardDraft() }) { Text("丟掉，從存檔開始") } },
    )
}
