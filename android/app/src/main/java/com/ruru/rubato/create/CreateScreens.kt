package com.ruru.rubato.create

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.ui.AppViewModel
import com.ruru.rubato.ui.GenerationUi
import com.ruru.rubato.ui.PageHeader
import com.ruru.rubato.ui.Screen
import java.util.Locale

/**
 * 簡化版 S3 選範圍：開始時間、長度兩條滑桿，「－」「＋」每次 1 秒（波形之後再做）。
 * 預設從 0:00 開始的前 1:30（歌不到 1:30 就整首），最短 10 秒、最長 5 分鐘（F1、DQ-02）。
 */
@Composable
fun RangeScreen(vm: AppViewModel) {
    val song = vm.song ?: return
    val duration = song.durationMs
    val maxStart = (duration - AppViewModel.MIN_LENGTH_MS).coerceAtLeast(0)
    fun setStart(value: Long) {
        val start = (value / 1000 * 1000).coerceIn(0, maxStart)
        vm.rangeStartMs = start
        vm.rangeLengthMs = vm.rangeLengthMs.coerceIn(AppViewModel.MIN_LENGTH_MS, maxLength(duration, start))
    }
    fun setLength(value: Long) {
        vm.rangeLengthMs = (value / 1000 * 1000).coerceIn(AppViewModel.MIN_LENGTH_MS, maxLength(duration, vm.rangeStartMs))
    }
    val start = vm.rangeStartMs
    val length = vm.rangeLengthMs
    val maxLen = maxLength(duration, start)
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        PageHeader(stringResource(R.string.s3_title)) { vm.go(Screen.GAMES) }
        Text(
            listOfNotNull(song.title ?: stringResource(R.string.common_untitled), song.artist, stringResource(R.string.s3_full_length, clock(duration))).joinToString(" · "),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        TimeRow(stringResource(R.string.s3_start), start, onMinus = { setStart(start - 1000) }, onPlus = { setStart(start + 1000) })
        Slider(
            value = start.toFloat(),
            onValueChange = { setStart(it.toLong()) },
            valueRange = 0f..maxOf(1f, maxStart.toFloat()),
            enabled = maxStart > 0,
        )
        TimeRow(stringResource(R.string.s3_length), length, onMinus = { setLength(length - 1000) }, onPlus = { setLength(length + 1000) })
        Slider(
            value = length.toFloat(),
            onValueChange = { setLength(it.toLong()) },
            valueRange = AppViewModel.MIN_LENGTH_MS.toFloat()..maxOf(AppViewModel.MIN_LENGTH_MS + 1f, maxLen.toFloat()),
            enabled = maxLen > AppViewModel.MIN_LENGTH_MS,
        )
        Text(stringResource(R.string.s3_range_summary, clock(start), clock(start + length)), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Button(onClick = vm::startGenerate) { Text(stringResource(R.string.s3_create)) }
    }
}

private fun maxLength(duration: Long, start: Long): Long =
    minOf(AppViewModel.MAX_LENGTH_MS, duration - start).coerceAtLeast(AppViewModel.MIN_LENGTH_MS)

@Composable
private fun TimeRow(label: String, value: Long, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.width(72.dp))
        OutlinedButton(onClick = onMinus) { Text("－") }
        Text(clock(value), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp))
        OutlinedButton(onClick = onPlus) { Text("＋") }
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
                Text(stringResource(R.string.s4_done_title, song.title ?: stringResource(R.string.common_untitled)), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.common_difficulty, generated.song.difficulty), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.s4_done_counts, counts.tap + counts.hold + counts.line, counts.tap, counts.hold, counts.line))
                Text(stringResource(R.string.s4_done_range, range, clock(vm.rangeLengthMs)))
                Text(
                    stringResource(
                        R.string.s4_done_timing,
                        generated.decodeMs, generated.analysisMs, generated.modelMs, generated.generateMs,
                        String.format(Locale.US, "%.1f", generated.song.chart.timing.bpm), generated.song.chart.sweep.periodMs,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
