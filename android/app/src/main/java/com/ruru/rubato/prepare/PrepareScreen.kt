package com.ruru.rubato.prepare

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ruru.rubato.core.audio.OutputDevice
import com.ruru.rubato.core.audio.OutputKind
import com.ruru.rubato.create.clock
import com.ruru.rubato.library.CoverImage
import com.ruru.rubato.library.rankText
import com.ruru.rubato.library.scoreText
import com.ruru.rubato.edit.ChartChanged
import com.ruru.rubato.play.StarTrailTheme
import com.ruru.rubato.ui.AppViewModel
import com.ruru.rubato.ui.PageHeader
import com.ruru.rubato.ui.Screen

private fun OutputDevice.label(): String {
    val kind = when (kind) {
        OutputKind.SPEAKER -> "喇叭"
        OutputKind.WIRED -> "有線耳機"
        OutputKind.BLUETOOTH -> "藍牙耳機"
        OutputKind.USB -> "USB"
        OutputKind.OTHER -> "其他"
    }
    return if (name.isBlank()) kind else "$kind $name"
}

/**
 * S14 準備開始（design S14）：每次開始都重新解碼（D-62）；沒有要提醒的事就讀完直接進 S5，
 * 有的話停在這頁，一次處理一項，處理完再檢查一次。
 */
@Composable
fun PrepareScreen(vm: AppViewModel) {
    val state = vm.prepare ?: return
    val game = state.game
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> vm.onSongPicked(uri) }
    BackHandler { vm.go(Screen.GAMES) }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
        PageHeader("準備開始") { vm.go(Screen.GAMES) }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverImage(game.song?.uri, 80.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(game.title, style = MaterialTheme.typography.titleLarge, maxLines = 1)
                Text(
                    listOfNotNull(game.artist, "${clock(game.rangeStartMs)}–${clock(game.rangeEndMs)}").joinToString(" · "),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("難度 ${game.difficulty}", style = MaterialTheme.typography.titleMedium)
                val best = state.bestRec
                if (best != null) {
                    Text("最佳 ${rankText(best.rank)}  ${scoreText(best.score)}")
                    if (ChartChanged.isChanged(best.scoreChartRev, state.chartRev)) Text(ChartChanged.LABEL, color = Color(StarTrailTheme.GOOD))
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (state.loaded) {
            val output = state.output
            Text(
                if (state.hasMusic) {
                    "輸出：${output?.label() ?: "—"}   ${if (state.offsetMs >= 0) "+" else ""}${state.offsetMs} ms"
                } else {
                    "沒有聲音：用固定的觸控補償 ${state.offsetMs} ms"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            if (state.callNotice) {
                Text("通話結束後再試", color = Color(StarTrailTheme.GOOD))
                OutlinedButton(onClick = vm::retryPrepare) { Text("重試") }
            }
            when (val alert = state.alerts.firstOrNull()) {
                is PrepareAlert.MissingMusic -> {
                    Text("找不到這首歌的檔案，這次沒有聲音", color = Color(StarTrailTheme.GOOD))
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(onClick = { vm.beginReassign(game.id); picker.launch(arrayOf("audio/*")) }) { Text("重新指定") }
                        Button(onClick = vm::acceptMissingMusic) { Text("開始") }
                    }
                }
                is PrepareAlert.Uncalibrated -> {
                    Text("「${alert.device.label()}」還沒校正過，先用這類裝置的預設值", color = Color(StarTrailTheme.GOOD))
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = { vm.go(Screen.CALIBRATE) }) { Text("先校正（約 10 秒）") }
                        OutlinedButton(onClick = vm::skipCalibration) { Text("跳過") }
                    }
                }
                is PrepareAlert.TouchLimit -> {
                    if (alert.fingers == null) {
                        Text(
                            "這個關卡最多同時 ${alert.simultaneous} 個點，還不知道這台手機能偵測幾根手指（系統保證 ${alert.guaranteed} 根）。",
                            color = Color(StarTrailTheme.GOOD),
                        )
                    } else {
                        Text(
                            "這個關卡最多同時 ${alert.simultaneous} 個點，這台手機測到 ${alert.fingers} 根手指。超過的點按不到，會算 Miss。",
                            color = Color(StarTrailTheme.GOOD),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (alert.fingers != null) OutlinedButton(onClick = { vm.openEditor(game.id) }) { Text("修改關卡") }
                        OutlinedButton(onClick = { vm.go(Screen.TOUCH_TEST) }) { Text(if (alert.fingers == null) "去測試" else "重新測試") }
                        Button(onClick = vm::acceptTouchLimit) { Text("照玩") }
                    }
                }
                null -> Unit
            }
        } else {
            Text("讀取歌曲 ${(state.progress * 100).toInt()}%", color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
        }
    }
}
