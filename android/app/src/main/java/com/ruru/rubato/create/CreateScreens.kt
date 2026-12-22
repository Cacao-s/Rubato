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
import androidx.compose.ui.unit.dp
import com.ruru.rubato.play.StarTrailTheme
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
        PageHeader("選範圍") { vm.go(Screen.GAMES) }
        Text(
            listOfNotNull(song.title, song.artist, "全長 ${clock(duration)}").joinToString(" · "),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        TimeRow("開始", start, onMinus = { setStart(start - 1000) }, onPlus = { setStart(start + 1000) })
        Slider(
            value = start.toFloat(),
            onValueChange = { setStart(it.toLong()) },
            valueRange = 0f..maxOf(1f, maxStart.toFloat()),
            enabled = maxStart > 0,
        )
        TimeRow("長度", length, onMinus = { setLength(length - 1000) }, onPlus = { setLength(length + 1000) })
        Slider(
            value = length.toFloat(),
            onValueChange = { setLength(it.toLong()) },
            valueRange = AppViewModel.MIN_LENGTH_MS.toFloat()..maxOf(AppViewModel.MIN_LENGTH_MS + 1f, maxLen.toFloat()),
            enabled = maxLen > AppViewModel.MIN_LENGTH_MS,
        )
        Text("範圍 ${clock(start)}–${clock(start + length)}（最短 10 秒、最長 5 分鐘）", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Button(onClick = vm::startGenerate) { Text("建立") }
    }
}

private fun maxLength(duration: Long, start: Long): Long =
    minOf(AppViewModel.MAX_LENGTH_MS, duration - start).coerceAtLeast(AppViewModel.MIN_LENGTH_MS)

@Composable
private fun TimeRow(label: String, value: Long, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.width(48.dp))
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
                Text("正在把「${song.title}」做成關卡（$range）", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(16.dp))
                for (s in GenerationStage.entries) {
                    val mark = when {
                        s.ordinal < stage.ordinal -> "✓"
                        s == stage -> "●"
                        else -> "○"
                    }
                    Text("$mark ${s.label}", color = if (s.ordinal <= stage.ordinal) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(16.dp))
                LinearProgressIndicator(progress = { overall(stage, progress) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("請留在這個畫面。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = vm::cancelGenerate) { Text("取消") }
                }
            }
        }
        is GenerationUi.Done -> {
            BackHandler { vm.go(Screen.GAMES) }
            val generated = state.generated
            val counts = generated.counts
            Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp)) {
                Text("「${song.title}」做好了！", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                Text("難度 ${generated.song.difficulty}", style = MaterialTheme.typography.titleLarge)
                Text("節奏點 ${counts.tap + counts.hold + counts.line} 個：點擊 ${counts.tap} · 長按 ${counts.hold} · 畫線 ${counts.line}")
                Text("範圍 $range（${clock(vm.rangeLengthMs)}）")
                Text(
                    "解碼 ${generated.decodeMs} ms · 分析 ${generated.analysisMs} ms · AI 模型 ${generated.modelMs} ms · 規則 ${generated.generateMs} ms" +
                        " · BPM ${String.format(Locale.US, "%.1f", generated.song.chart.timing.bpm)} · 判定線一趟 ${generated.song.chart.sweep.periodMs} ms",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (generated.modelProblems.isNotEmpty()) {
                    Text("AI 模型沒跑成，這次只用節拍和起音排：${generated.modelProblems.joinToString("；")}", color = Color(StarTrailTheme.GOOD))
                }
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    OutlinedButton(onClick = { vm.go(Screen.GAMES) }) { Text("回我的遊戲") }
                    vm.createdGameId?.let { id ->
                        OutlinedButton(onClick = { vm.openEditor(id) }) { Text("先修改") }
                        Button(onClick = { vm.openPrepare(id) }) { Text("開始玩") }
                    }
                }
            }
        }
        is GenerationUi.Failed -> {
            BackHandler { vm.go(Screen.RANGE) }
            Column(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp)) {
                Text("沒做成：${state.message}", style = MaterialTheme.typography.titleLarge, color = Color(StarTrailTheme.GOOD))
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    OutlinedButton(onClick = { vm.go(Screen.GAMES) }) { Text("換一首") }
                    if (state.retryRange) OutlinedButton(onClick = { vm.go(Screen.RANGE) }) { Text("換一段") }
                    Button(onClick = vm::startGenerate) { Text("再試一次") }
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
