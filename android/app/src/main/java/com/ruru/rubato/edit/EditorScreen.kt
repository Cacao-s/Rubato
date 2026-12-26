package com.ruru.rubato.edit

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.ruru.rubato.core.edit.RangePlan
import com.ruru.rubato.R
import com.ruru.rubato.core.edit.SnapDivision
import com.ruru.rubato.play.PlayLayout
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.ui.Button
import com.ruru.rubato.ui.OutlinedButton
import com.ruru.rubato.ui.TextButton
import kotlinx.coroutines.isActive
import kotlin.math.roundToLong

/** S8 修改關卡：上方工具列、左欄模式、中間遊玩區（一趟一頁）、右欄、下方時間軸；S30、S31、S32、S33 疊在上面 */
@Composable
fun EditorScreen(c: EditorController) {
    LaunchedEffect(c) {
        while (isActive) androidx.compose.runtime.withFrameNanos { c.tick() }
    }
    BackHandler { c.requestExit() }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBar(c)
            val missing = c.songState == SongState.Missing
            if (missing) Banner(stringResource(R.string.s8_music_missing), stringResource(R.string.s8_reassign)) { c.requestReassign() }
            val crowded = c.crowdedTimes
            if (crowded.isNotEmpty() && !missing) {
                Banner(stringResource(R.string.s8_crowded, crowded.size, c.maxFingers ?: 0), stringResource(R.string.s8_crowded_next)) { c.nextCrowded() }
            }
            Row(Modifier.weight(1f).fillMaxWidth()) {
                LeftColumn(c)
                Box(Modifier.weight(1f).fillMaxSize()) { PlayArea(c) }
                RightColumn(c)
            }
            Timeline(c)
        }
        when (c.panel) {
            EditPanel.DENSITY -> Box(Modifier.align(Alignment.BottomCenter)) { DensityPanel(c) }
            EditPanel.RANGE -> Box(Modifier.align(Alignment.BottomCenter)) { RangePanel(c) { c.requestReassign() } }
            EditPanel.NONE -> Unit
        }
        if (c.showDraftDialog) DraftDialog(c)
        c.songMismatch?.let { SongMismatchDialog(it, c) { c.requestReassign() } }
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
        TextButton(onClick = { c.requestExit() }) { Text(stringResource(R.string.s8_back)) }
        val delta = c.difficultyDelta
        val deltaText = if (delta >= 0) "+$delta" else "$delta"
        // 歌名太長時加省略號，難度一定看得到
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(c.displayTitle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.s8_difficulty, c.state.difficulty, deltaText), maxLines = 1)
        }
        TextButton(onClick = { c.undo() }, enabled = c.canUndo) { Text(stringResource(R.string.s8_undo)) }
        TextButton(onClick = { c.redo() }, enabled = c.canRedo) { Text(stringResource(R.string.s8_redo)) }
        TextButton(onClick = { c.openRange() }) { Text(stringResource(R.string.s8_range)) }
        TextButton(onClick = { c.openDensity() }) { Text(stringResource(R.string.s8_density)) }
        Button(onClick = { c.save() }, enabled = c.canSave && c.isDirty) { Text(stringResource(R.string.s8_save)) }
    }
}

@Composable
private fun Banner(text: String, action: String, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Color(AppTheme.BG_BOTTOM)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f))
        TextButton(onClick = onAction) { Text(action) }
    }
}

/** Pixel 4 橫拿的中間區域只有約 190dp 高：晶片的最小觸控高度從 48dp 降到 40dp，欄位才排得下 */
private val CompactTarget = 40.dp

@Composable
private fun CompactChip(selected: Boolean, label: String, onClick: () -> Unit) {
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides CompactTarget) {
        FilterChip(selected, onClick, { Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1) })
    }
}

@Composable
private fun LeftColumn(c: EditorController) {
    Column(
        Modifier.width(168.dp).padding(horizontal = 6.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.s8_mode), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            CompactChip(c.mode == EditMode.ADD, stringResource(R.string.s8_mode_add)) { c.mode = EditMode.ADD }
            CompactChip(c.mode == EditMode.REMOVE, stringResource(R.string.s8_mode_remove)) { c.mode = EditMode.REMOVE }
        }
        if (c.mode == EditMode.ADD) {
            for (hint in listOf(R.string.s8_hint_add_tap, R.string.s8_hint_add_hold, R.string.s8_hint_add_line)) {
                Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Text(stringResource(R.string.s8_hint_remove), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RightColumn(c: EditorController) {
    Column(
        Modifier.width(300.dp).padding(horizontal = 6.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.s8_snap), Modifier.width(54.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (option in listOf(SnapDivision.HALF, SnapDivision.QUARTER, SnapDivision.THIRD, SnapDivision.OFF)) {
                CompactChip(c.snap == option, stringResource(option.labelRes)) { c.chooseSnap(option) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.s8_speed), Modifier.width(54.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for ((value, label) in listOf(1f to "1×", 0.75f to "0.75×", 0.5f to "0.5×")) {
                CompactChip(c.speed == value, label) { c.changeSpeed(value) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { c.requestTrial() }) { Text(stringResource(R.string.s8_trial), maxLines = 1) }
            Column {
                Text(stringResource(R.string.s8_points), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.s8_points_auto, c.state.autoCount), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.s8_points_manual, c.state.manualCount), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun PlayArea(c: EditorController) {
    val resources = LocalContext.current.resources
    val renderer = remember(resources) { EditorRenderer(resources) }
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
            TextButton(onClick = { c.previousPass() }) { Text(stringResource(R.string.s8_prev_pass)) }
            TextButton(onClick = { c.togglePlay() }) { Text(if (c.playing) "❚❚" else "▶") }
            TextButton(onClick = { c.nextPass() }) { Text(stringResource(R.string.s8_next_pass)) }
            TextButton(onClick = { c.stepBack() }) { Text(stringResource(R.string.s8_step_back)) }
            TextButton(onClick = { c.stepForward() }) { Text(stringResource(R.string.s8_step_forward)) }
            Text(EditorRenderer.position(c.timeMs, s.rangeEndMs))
            val song = c.songState
            if (song is SongState.Loading) {
                Text(
                    stringResource(R.string.s8_loading_song, (song.progress * 100).toInt()),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp),
                )
            }
        }
        val wave = c.waveform
        val crowded = c.crowdedTimes
        val crowdedMark = rememberTextMeasurer().measure("!", MaterialTheme.typography.labelLarge.copy(color = Color(AppTheme.GOOD), fontWeight = FontWeight.Bold))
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
            drawRect(Color(AppTheme.BG_BOTTOM))
            if (wave != null) {
                val bar = w / wave.size
                for (i in wave.indices) {
                    val half = wave[i] * h * 0.25f
                    drawRect(Color(AppTheme.SUBTLE).copy(alpha = 0.5f), Offset(i * bar, h * 0.3f - half), androidx.compose.ui.geometry.Size(bar, half * 2 + 1f))
                }
            }
            val span = (s.rangeEndMs - s.rangeStartMs).toFloat()
            for (note in s.playable) {
                val x = (note.t - s.rangeStartMs) / span * w
                drawLine(Color(AppTheme.TAP), Offset(x, h * 0.62f), Offset(x, h * 0.95f), 1.5f)
            }
            for (time in crowded) {
                val x = (time - s.rangeStartMs) / span * w
                drawText(crowdedMark, topLeft = Offset((x - crowdedMark.size.width / 2f).coerceIn(0f, w - crowdedMark.size.width), 0f))
            }
            val px = (c.timeMs - s.rangeStartMs) / span * w
            drawLine(Color(AppTheme.ACCENT), Offset(px, 0f), Offset(px, h), 3f)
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
                Text(stringResource(R.string.s30_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { c.densityReset(); value = 1f }) { Text(stringResource(R.string.s30_reset)) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { c.closePanel() }) { Text(stringResource(R.string.s30_done)) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.s30_less))
                Spacer(Modifier.width(12.dp))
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
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.s30_more))
                Spacer(Modifier.width(24.dp))
                Text(stringResource(R.string.s30_current, "%.1f".format(java.util.Locale.US, value)), color = MaterialTheme.colorScheme.primary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Text(stringResource(R.string.s30_auto_count, c.densityBeforeAuto, s.autoCount))
                Text(stringResource(R.string.s30_manual_count, s.manualCount))
            }
            Text(stringResource(R.string.s30_difficulty, c.densityBeforeDifficulty, s.difficulty))
            if (c.densityMaxedOut) Text(stringResource(R.string.s30_maxed_out), color = Color(AppTheme.PERFECT))
            Text(stringResource(R.string.s30_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.s30_reset_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** S31 改範圍面板：範圍控制沿用 S3（[RangeSelector]：整首波形、拖兩端、「－」「＋」），加試聽 */
@Composable
private fun RangePanel(c: EditorController, onPick: () -> Unit) {
    val resources = LocalContext.current.resources
    val plan = c.rangePlan
    val s = c.state
    val busy = c.extendProgress != null
    val maxEnd = c.songDurationLimit ?: maxOf(s.chart.analyzed.maxOfOrNull { it.endMs } ?: s.rangeEndMs, s.rangeEndMs)
    val noMusic = plan is RangePlan.NoMusic
    Surface(Modifier.fillMaxWidth().heightIn(max = 300.dp), color = MaterialTheme.colorScheme.surfaceVariant, tonalElevation = 6.dp) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.s31_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { c.closePanel() }) { Text(stringResource(R.string.common_cancel)) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { c.applyRange() }, enabled = !busy && (plan is RangePlan.Immediate || plan is RangePlan.NeedAnalysis)) { Text(stringResource(R.string.s31_apply)) }
            }
            RangeSelector(
                maxMs = maxEnd,
                startMs = c.draftStartMs,
                endMs = c.draftEndMs,
                waveform = c.wholeWaveform,
                enabled = !busy,
                onChange = { start, end ->
                    c.draftStartMs = start
                    c.draftEndMs = end
                },
            )
            Text(stringResource(R.string.s31_original, minuteSecond(s.rangeStartMs), minuteSecond(s.rangeEndMs)))
            Text(describeRange(resources, plan), color = MaterialTheme.colorScheme.primary)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val enabled = !busy && !noMusic && c.canPreview
                OutlinedButton(onClick = { c.togglePreview(RangePreview.START) }, enabled = enabled) {
                    Text(stringResource(if (c.previewing == RangePreview.START) R.string.s31_preview_stop else R.string.s31_preview_start))
                }
                OutlinedButton(onClick = { c.togglePreview(RangePreview.END) }, enabled = enabled) {
                    Text(stringResource(if (c.previewing == RangePreview.END) R.string.s31_preview_stop else R.string.s31_preview_end))
                }
                if (noMusic) TextButton(onClick = onPick) { Text(stringResource(R.string.s8_reassign)) }
            }
            c.wholeProgress?.let { Text(stringResource(R.string.s31_reading_song, (it * 100).toInt()), style = MaterialTheme.typography.bodySmall) }
            if (c.wholeTooLong) Text(stringResource(R.string.s31_no_wave), style = MaterialTheme.typography.bodySmall)
            c.extendProgress?.let {
                Text("${stringResource(R.string.s31_progress, it.segment + 1, it.total)} · ${stringResource(it.stage.labelRes)}")
                LinearProgressIndicator(progress = { it.fraction }, modifier = Modifier.fillMaxWidth())
            }
            c.rangeMessage?.let { Text(it.resolve(resources), color = Color(AppTheme.GOOD)) }
        }
    }
}

/** S32 離開修改 */
@Composable
private fun ExitDialog(c: EditorController) {
    AlertDialog(
        onDismissRequest = { c.dismissExitDialog() },
        title = { Text(stringResource(R.string.s32_title)) },
        text = {
            Column {
                Text(stringResource(R.string.s32_body))
                if (!c.canSave) Text(stringResource(R.string.s32_need_note), color = Color(AppTheme.GOOD))
            }
        },
        confirmButton = { Button(onClick = { c.saveAndLeave() }, enabled = c.canSave) { Text(stringResource(R.string.s32_save_leave)) } },
        dismissButton = {
            Row {
                TextButton(onClick = { c.discardAndLeave() }) { Text(stringResource(R.string.s32_discard)) }
                TextButton(onClick = { c.dismissExitDialog() }) { Text(stringResource(R.string.common_cancel)) }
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
        title = { Text(stringResource(R.string.s33_title, time)) },
        text = { Text(stringResource(R.string.s33_body)) },
        confirmButton = { Button(onClick = { c.resumeDraft() }) { Text(stringResource(R.string.s33_resume)) } },
        dismissButton = { TextButton(onClick = { c.discardDraft() }) { Text(stringResource(R.string.s33_discard)) } },
    )
}

/** S33 之前的 S16 歌對不上（D-70）：關卡記的和現在讀到的歌名、長度不同，可以照樣使用，或換一首 */
@Composable
private fun SongMismatchDialog(prompt: SongMismatchPrompt, c: EditorController, onChange: () -> Unit) {
    val none = stringResource(R.string.s16_no_title)
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(if (prompt.mismatch.titleDiffers) R.string.s16_title_song else R.string.s16_title_length)) },
        text = {
            Column {
                Text(stringResource(R.string.s16_old, prompt.recordedTitle ?: none, minuteSecond(prompt.recordedDurationMs)))
                Text(stringResource(R.string.s16_current, prompt.foundTitle ?: none, minuteSecond(prompt.foundDurationMs)))
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.s16_warning))
            }
        },
        confirmButton = { TextButton(onClick = { c.keepMismatchedSong() }) { Text(stringResource(R.string.s16_use_anyway)) } },
        dismissButton = { TextButton(onClick = onChange) { Text(stringResource(R.string.common_other_song)) } },
    )
}
