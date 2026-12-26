package com.ruru.rubato.create

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.ruru.rubato.audio.AudioInterruptionMonitor
import com.ruru.rubato.prototype.DevTools
import com.ruru.rubato.audio.OutputDeviceTracker
import com.ruru.rubato.edit.ListenButton
import com.ruru.rubato.edit.RangeSelector
import com.ruru.rubato.edit.WaveformStatus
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.ruru.rubato.R
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.ui.AppViewModel
import com.ruru.rubato.ui.Button
import com.ruru.rubato.ui.GenerationUi
import com.ruru.rubato.ui.OutlinedButton
import com.ruru.rubato.ui.PageHeader
import com.ruru.rubato.ui.Screen
import com.ruru.rubato.ui.TextButton
import java.util.Locale

/**
 * S3 選範圍（design S3）：整首波形加兩個可拖的把手（[RangeSelector]，和 S31 共用），開始、結束各一組「－」「＋」，
 * 「從開始聽」「聽結束前 5 秒」，「建立」。預設從 0:00 開始的前 1:30（歌不到 1:30 就整首），最短 10 秒、最長 5 分鐘（F1、DQ-02）。
 */
@Composable
fun RangeScreen(vm: AppViewModel) {
    val song = vm.song ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val duration = song.durationMs
    val start = vm.rangeStartMs
    val end = start + vm.rangeLengthMs
    val length = vm.rangeLengthMs
    lateinit var preview: SongPreview
    val sound = remember(song) {
        AudioInterruptionMonitor(context, OutputDeviceTracker(context)) {
            if (it.reason != AudioInterruptionMonitor.Reason.OUTPUT_CHANGED) preview.stop()
        }
    }
    preview = remember(song) {
        SongPreview(context, scope) {
            sound.start()
            sound.requestFocus()
        }
    }
    DisposableEffect(song) {
        preview.read(song.source, duration)
        val owner = context as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) preview.stop() }
        owner?.lifecycle?.addObserver(observer)
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            preview.release()
            sound.stop()
        }
    }
    val problem = when {
        length < AppViewModel.MIN_LENGTH_MS -> R.string.s31_problem_too_short
        length > AppViewModel.MAX_LENGTH_MS -> R.string.s31_problem_too_long
        else -> null
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { PageHeader(stringResource(R.string.s3_title), vm::backToSongs) }
            OutlinedButton(onClick = vm::backToSongs) { Text(stringResource(R.string.common_other_song)) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Text(
                listOfNotNull(song.title ?: stringResource(R.string.common_untitled), song.artist, stringResource(R.string.s3_full_length, clock(duration))).joinToString(" · "),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Spacer(Modifier.height(8.dp))
            RangeSelector(
                maxMs = duration,
                startMs = start,
                endMs = end,
                waveform = preview.waveform,
                enabled = true,
                onChange = { newStart, newEnd ->
                    preview.stop()
                    vm.rangeStartMs = newStart
                    vm.rangeLengthMs = newEnd - newStart
                },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    if (problem != null) stringResource(problem) else stringResource(R.string.s3_range_summary, clock(start), clock(end)),
                    Modifier.weight(1f),
                    color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                WaveformStatus(preview)
            }
            preview.notice?.let { Text(it.text(), color = Color(AppTheme.GOOD)) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (which in RangePreview.entries) ListenButton(which, preview) { preview.toggle(which, start, end) }
            Spacer(Modifier.weight(1f))
            Button(onClick = vm::startGenerate, enabled = problem == null) { Text(stringResource(R.string.s3_create)) }
        }
    }
}

/** 簡化版 S4 產生中：階段、整體進度、取消；完成、失敗 */
@Composable
fun GenerateScreen(vm: AppViewModel) {
    val song = vm.song ?: return
    val range = "${clock(vm.rangeStartMs)}–${clock(vm.rangeStartMs + vm.rangeLengthMs)}"
    when (val state = vm.generation) {
        is GenerationUi.Running, GenerationUi.Idle -> {
            var asking by remember { mutableStateOf(false) }
            BackHandler { asking = true }
            if (asking) CancelDialog(onKeep = { asking = false }, onCancel = vm::cancelGenerate)
            val stage = (state as? GenerationUi.Running)?.stage ?: GenerationStage.DECODE
            val progress = (state as? GenerationUi.Running)?.progress ?: 0f
            Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp)) {
                Text(stringResource(R.string.s4_title, song.title ?: stringResource(R.string.common_untitled), range), style = MaterialTheme.typography.titleLarge)
                if (vm.generationInterrupted) Text(stringResource(R.string.s4_interrupted), color = Color(AppTheme.GOOD))
                Spacer(Modifier.height(16.dp))
                for (s in GenerationStage.entries) {
                    val mark = when {
                        s.ordinal < stage.ordinal -> "✓"
                        s == stage -> "●"
                        else -> "○"
                    }
                    Text("$mark ${stringResource(s.labelRes)}", color = if (s.ordinal <= stage.ordinal) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(progress = { overall(stage, progress) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.s4_stay), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = { asking = true }) { Text(stringResource(R.string.common_cancel)) }
                }
            }
        }
        is GenerationUi.Done -> {
            BackHandler { vm.go(Screen.GAMES) }
            val generated = state.generated
            val counts = generated.counts
            Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp)) {
                Text(stringResource(R.string.s4_done_title, song.title ?: stringResource(R.string.common_untitled)), style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.common_difficulty, generated.song.difficulty), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.s4_done_counts, counts.tap + counts.hold + counts.line, counts.tap, counts.hold, counts.line))
                Text(stringResource(R.string.s4_done_range, range, clock(vm.rangeLengthMs)))
                if (DevTools.enabled) {
                    Text(
                        stringResource(
                            R.string.s4_done_timing,
                            generated.decodeMs, generated.analysisMs, generated.modelMs, generated.generateMs,
                            String.format(Locale.US, "%.1f", generated.song.chart.timing.bpm), generated.song.chart.sweep.periodMs,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (generated.modelProblems.isNotEmpty()) {
                    Text(stringResource(R.string.s4_model_problems, generated.modelProblems.joinToString("; ")), color = Color(AppTheme.GOOD))
                }
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    OutlinedButton(onClick = { vm.go(Screen.GAMES) }) { Text(stringResource(R.string.common_back_to_games)) }
                    vm.createdGameId?.let { id ->
                        OutlinedButton(onClick = { vm.openEditor(id) }) { Text(stringResource(R.string.s4_edit_first)) }
                        Button(onClick = { vm.openPrepare(id) }) { Text(stringResource(R.string.s4_play)) }
                    }
                }
            }
        }
        is GenerationUi.Failed -> {
            BackHandler { vm.go(Screen.RANGE) }
            Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp)) {
                Text(stringResource(R.string.s4_failed, state.message.text()), style = MaterialTheme.typography.titleLarge, color = Color(AppTheme.GOOD))
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    OutlinedButton(onClick = { vm.go(Screen.GAMES) }) { Text(stringResource(R.string.common_back_to_games)) }
                    when (state.remedy) {
                        GenerationUi.Remedy.OTHER_SONG -> Button(onClick = vm::backToSongs) { Text(stringResource(R.string.common_other_song)) }
                        GenerationUi.Remedy.OTHER_RANGE -> Button(onClick = { vm.go(Screen.RANGE) }) { Text(stringResource(R.string.s4_other_range)) }
                        GenerationUi.Remedy.TRY_AGAIN -> Button(onClick = vm::startGenerate) { Text(stringResource(R.string.common_try_again)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CancelDialog(onKeep: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.s4_cancel_title)) },
        text = { Text(stringResource(R.string.s4_cancel_body)) },
        confirmButton = { TextButton(onClick = onKeep) { Text(stringResource(R.string.s4_cancel_keep)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.s4_cancel_confirm)) } },
    )
}

/** 四個階段合成一條整體進度 */
private fun overall(stage: GenerationStage, progress: Float): Float {
    var done = 0f
    for (s in GenerationStage.entries) if (s.ordinal < stage.ordinal) done += s.weight
    return (done + stage.weight * progress.coerceIn(0f, 1f)).coerceIn(0f, 1f)
}

fun clock(ms: Long): String {
    val seconds = ms / 1000
    return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
}
