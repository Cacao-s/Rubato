package com.ruru.rubato.prepare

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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ruru.rubato.create.clock
import com.ruru.rubato.library.CoverImage
import com.ruru.rubato.library.displayTitle
import com.ruru.rubato.library.rankText
import com.ruru.rubato.library.scoreText
import com.ruru.rubato.library.speedText
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.ruru.rubato.R
import com.ruru.rubato.audio.AudioInterruptionMonitor
import com.ruru.rubato.audio.OutputDeviceTracker
import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.edit.ChartChanged
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.settings.ScrollHintColumn
import com.ruru.rubato.settings.formatOffset
import com.ruru.rubato.settings.outputLabel
import com.ruru.rubato.ui.AppViewModel
import com.ruru.rubato.ui.Button
import com.ruru.rubato.ui.OutlinedButton
import com.ruru.rubato.ui.PageHeader
import com.ruru.rubato.ui.Screen

/**
 * S14 準備開始（design S14）：每次開始都重新解碼（D-62）；沒有要提醒的事就讀完直接進 S5，
 * 有的話停在這頁，一次處理一項，處理完再檢查一次。
 */
@Composable
fun PrepareScreen(vm: AppViewModel) {
    val state = vm.prepare ?: return
    val game = state.game
    val context = LocalContext.current
    BackHandler { vm.go(Screen.GAMES) }
    DisposableEffect(vm) {
        val outputs = AudioInterruptionMonitor(context, OutputDeviceTracker(context)) { vm.onPrepareOutputChanged() }
        outputs.start()
        onDispose { outputs.stop() }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
        PageHeader(stringResource(R.string.s14_title)) { vm.go(Screen.GAMES) }
        ScrollHintColumn(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CoverImage(game.song?.uri, 80.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(game.displayTitle(), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(game.artist, "${clock(game.rangeStartMs)}–${clock(game.rangeEndMs)}").joinToString(" · "),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(Modifier.padding(start = 16.dp), horizontalAlignment = Alignment.End) {
                    Text(stringResource(R.string.common_difficulty, game.difficulty), style = MaterialTheme.typography.titleMedium)
                    if (game.speed != PlaySpeed.NORMAL) Text(stringResource(R.string.common_speed, speedText(game.speed)), style = MaterialTheme.typography.titleMedium)
                    val best = state.bestRec
                    if (best != null) {
                        Text(stringResource(R.string.s14_best, rankText(best.rank), scoreText(best.score)))
                        if (ChartChanged.isChanged(best.scoreChartRev, state.chartRev)) Text(stringResource(R.string.common_chart_changed), color = Color(AppTheme.GOOD))
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            if (state.loaded) {
                val output = state.output
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        if (state.hasMusic) {
                            stringResource(R.string.s14_output, output?.let { outputLabel(it) } ?: "—", formatOffset(state.offsetMs))
                        } else {
                            stringResource(R.string.s14_no_sound, state.offsetMs)
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (state.hasMusic && output != null && state.alerts.firstOrNull() !is PrepareAlert.Uncalibrated) {
                        OutlinedButton(onClick = vm::openCalibration) { Text(stringResource(R.string.s14_recalibrate), maxLines = 1) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (state.callNotice) {
                    Text(stringResource(R.string.s14_call_notice), color = Color(AppTheme.GOOD))
                    OutlinedButton(onClick = vm::retryPrepare) { Text(stringResource(R.string.common_retry)) }
                }
                when (val alert = state.alerts.firstOrNull()) {
                    is PrepareAlert.MissingMusic -> {
                        Text(stringResource(R.string.s14_missing_music), color = Color(AppTheme.GOOD))
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = { vm.openReassignPicker(game.id) }) { Text(stringResource(R.string.s14_reassign)) }
                            Button(onClick = vm::acceptMissingMusic) { Text(stringResource(R.string.common_start)) }
                        }
                    }
                    is PrepareAlert.Uncalibrated -> {
                        Text(stringResource(R.string.s14_uncalibrated, outputLabel(alert.device)), color = Color(AppTheme.GOOD))
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = vm::openCalibration) { Text(stringResource(R.string.s14_calibrate_first)) }
                            OutlinedButton(onClick = vm::skipCalibration) { Text(stringResource(R.string.s14_skip)) }
                        }
                    }
                    is PrepareAlert.TouchLimit -> {
                        if (alert.fingers == null) {
                            Text(
                                stringResource(R.string.s14_touch_unknown, alert.simultaneous, alert.guaranteed),
                                color = Color(AppTheme.GOOD),
                            )
                        } else {
                            Text(
                                stringResource(R.string.s14_touch_known, alert.simultaneous, alert.fingers),
                                color = Color(AppTheme.GOOD),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (alert.fingers != null) OutlinedButton(onClick = { vm.openEditor(game.id) }) { Text(stringResource(R.string.common_edit_level)) }
                            OutlinedButton(onClick = { vm.go(Screen.TOUCH_TEST) }) { Text(stringResource(if (alert.fingers == null) R.string.s14_touch_test else R.string.s14_touch_retest)) }
                            Button(onClick = vm::acceptTouchLimit) { Text(stringResource(R.string.s14_play_anyway)) }
                        }
                    }
                    null -> Unit
                }
            } else {
                Text(stringResource(R.string.s14_loading, (state.progress * 100).toInt()), color = MaterialTheme.colorScheme.onSurfaceVariant)
                LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
