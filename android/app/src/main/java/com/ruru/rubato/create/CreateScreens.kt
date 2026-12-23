package com.ruru.rubato.create

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.ruru.rubato.audio.AudioFileDecoder
import com.ruru.rubato.prototype.DevTools
import com.ruru.rubato.audio.MusicPlayer
import com.ruru.rubato.core.audio.DecodedPcm
import com.ruru.rubato.core.audio.Waveform
import com.ruru.rubato.edit.EditorController
import com.ruru.rubato.edit.RangePreview
import com.ruru.rubato.edit.RangeSelector
import com.ruru.rubato.library.PickMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.ui.AppViewModel
import com.ruru.rubato.ui.GenerationUi
import com.ruru.rubato.ui.PageHeader
import com.ruru.rubato.ui.Screen
import java.util.Locale

/**
 * S3 選範圍（design S3）：整首波形加兩個可拖的把手（[RangeSelector]，和 S31 共用），開始、結束各一組「－」「＋」，
 * 「從開始聽」「聽結束前 5 秒」，「建立」。預設從 0:00 開始的前 1:30（歌不到 1:30 就整首），最短 10 秒、最長 5 分鐘（F1、DQ-02）。
 * 進來就讀整首（讀完才有波形和試聽，沒讀完也能拖、能建立）；歌超過 10 分鐘不讀。
 */
@Composable
fun RangeScreen(vm: AppViewModel) {
    val song = vm.song ?: return
    val context = LocalContext.current
    val duration = song.durationMs
    val start = vm.rangeStartMs
    val end = start + vm.rangeLengthMs
    val length = vm.rangeLengthMs
    var pcm by remember(song) { mutableStateOf<DecodedPcm?>(null) }
    var waveform by remember(song) { mutableStateOf<FloatArray?>(null) }
    var progress by remember(song) { mutableStateOf<Float?>(null) }
    var tooLong by remember(song) { mutableStateOf(duration > EditorController.WHOLE_READ_MAX_MS) }
    var previewing by remember(song) { mutableStateOf<RangePreview?>(null) }
    var player by remember(song) { mutableStateOf<MusicPlayer?>(null) }
    var previewStopMs by remember(song) { mutableStateOf(0L) }

    fun stopPreview() {
        player?.release()
        player = null
        previewing = null
    }
    LaunchedEffect(song) {
        if (duration > EditorController.WHOLE_READ_MAX_MS) return@LaunchedEffect
        progress = 0f
        try {
            val decoded = withContext(Dispatchers.Default) {
                AudioFileDecoder(context).decode(
                    source = song.source,
                    startUs = 0,
                    endUs = duration * 1000,
                    onProgress = { progress = it },
                    isCancelled = { !isActive },
                )
            }
            pcm = decoded
            waveform = withContext(Dispatchers.Default) { Waveform.peaks(decoded, 0, duration, EditorController.WHOLE_WAVEFORM_BUCKETS) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            tooLong = true
        } catch (_: OutOfMemoryError) {
            tooLong = true
        } finally {
            progress = null
        }
    }
    DisposableEffect(song) { onDispose { stopPreview() } }
    LaunchedEffect(previewing) {
        while (previewing != null) {
            val current = player
            if (current != null && current.songTimeAt(System.nanoTime()) / 1000 >= previewStopMs) stopPreview()
            delay(100)
        }
    }
    fun togglePreview(which: RangePreview) {
        if (previewing == which) {
            stopPreview()
            return
        }
        val decoded = pcm ?: return
        stopPreview()
        val from = if (which == RangePreview.START) start else maxOf(start, end - EditorController.PREVIEW_END_MS)
        previewStopMs = end
        val next = MusicPlayer(decoded)
        player = next
        previewing = which
        next.playFrom(from * 1000)
    }
    fun change(newStart: Long, newEnd: Long) {
        stopPreview()
        vm.rangeStartMs = newStart
        vm.rangeLengthMs = newEnd - newStart
    }

    val problem = when {
        length < AppViewModel.MIN_LENGTH_MS -> R.string.s31_problem_too_short
        length > AppViewModel.MAX_LENGTH_MS -> R.string.s31_problem_too_long
        else -> null
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { PageHeader(stringResource(R.string.s3_title)) { vm.go(Screen.GAMES) } }
            OutlinedButton(onClick = { vm.openSongPicker(PickMode.NewGame) }) { Text(stringResource(R.string.common_other_song)) }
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
                waveform = waveform,
                enabled = true,
                onChange = ::change,
            )
            progress?.let { Text(stringResource(R.string.s31_reading_song, (it * 100).toInt()), style = MaterialTheme.typography.bodySmall) }
            if (tooLong) Text(stringResource(R.string.s31_no_wave), style = MaterialTheme.typography.bodySmall)
            Text(
                if (problem != null) stringResource(problem) else stringResource(R.string.s3_range_summary, clock(start), clock(end)),
                color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val canPreview = pcm != null
            OutlinedButton(onClick = { togglePreview(RangePreview.START) }, enabled = canPreview) {
                Text(stringResource(if (previewing == RangePreview.START) R.string.s31_preview_stop else R.string.s31_preview_start), maxLines = 1)
            }
            OutlinedButton(onClick = { togglePreview(RangePreview.END) }, enabled = canPreview) {
                Text(stringResource(if (previewing == RangePreview.END) R.string.s31_preview_stop else R.string.s31_preview_end), maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            Button(onClick = { stopPreview(); vm.startGenerate() }, enabled = problem == null) { Text(stringResource(R.string.s3_create)) }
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
            BackHandler(onBack = vm::cancelGenerate)
            val stage = (state as? GenerationUi.Running)?.stage ?: GenerationStage.DECODE
            val progress = (state as? GenerationUi.Running)?.progress ?: 0f
            Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp)) {
                Text(stringResource(R.string.s4_title, song.title ?: stringResource(R.string.common_untitled), range), style = MaterialTheme.typography.titleLarge)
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
                    OutlinedButton(onClick = vm::cancelGenerate) { Text(stringResource(R.string.common_cancel)) }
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
                    OutlinedButton(onClick = { vm.go(Screen.GAMES) }) { Text(stringResource(R.string.common_other_song)) }
                    if (state.retryRange) OutlinedButton(onClick = { vm.go(Screen.RANGE) }) { Text(stringResource(R.string.s4_other_range)) }
                    Button(onClick = vm::startGenerate) { Text(stringResource(R.string.common_try_again)) }
                }
            }
        }
    }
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
