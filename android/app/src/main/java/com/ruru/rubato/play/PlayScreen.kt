package com.ruru.rubato.play

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.ruru.rubato.R
import com.ruru.rubato.core.geometry.Geometry
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * S5 遊玩、S6 暫停（D-19：遊玩區是 SurfaceView，暫停鍵和暫停選單用 Compose 疊上去）。
 * 遊玩中藏系統列（sticky 沉浸模式，D-18）；離開時恢復，並把更新率的要求還原。
 * 這個畫面拆掉時不釋放 [controller]：Activity 重建（換語言、深淺色、字級）也會拆掉重建，
 * 這一局要留著接著玩；釋放由 `AppViewModel` 在離開遊玩時做（修正 I）。
 */
@Composable
fun PlayScreen(controller: PlayController, onExit: () -> Unit) {
    val activity = LocalContext.current as? Activity
    val difficultyLabel = stringResource(R.string.common_difficulty, controller.song.difficulty)
    val silentLabel = stringResource(R.string.s5_silent)
    SideEffect { controller.setSceneLabels(difficultyLabel, silentLabel) }
    DisposableEffect(controller) {
        val window = activity?.window
        val insets = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        insets?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            insets?.show(WindowInsetsCompat.Type.systemBars())
            window?.let { w -> w.attributes = w.attributes.also { it.preferredDisplayModeId = 0 } }
        }
    }
    LaunchedEffect(controller) {
        if (controller.phase == PlayPhase.Loading) controller.start()
    }
    BackHandler { controller.onBack() }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(AppTheme.BG_TOP))) {
        AndroidView(factory = { PlayView(it, controller) }, modifier = Modifier.fillMaxSize())

        val aspect = 16f / 9f
        val wide = maxWidth / maxHeight > aspect
        val playWidth = if (wide) maxHeight * aspect else maxWidth
        val playHeight = if (wide) maxHeight else maxWidth / aspect
        val left = (maxWidth - playWidth) / 2
        val top = (maxHeight - playHeight) / 2
        // 暫停鍵整個落在不放節奏點的範圍裡（Geometry.PAUSE_RIGHT、PAUSE_BOTTOM）；遊玩區比 360 dp 矮時才會縮小
        val pauseSize = minOf(
            PAUSE_DP,
            playWidth * Geometry.PAUSE_RIGHT.toFloat() - PAUSE_LEFT_DP,
            playHeight * Geometry.PAUSE_BOTTOM.toFloat() - PAUSE_TOP_DP,
        )

        when (val phase = controller.phase) {
            PlayPhase.Playing -> PauseButton(Modifier.offset(left + PAUSE_LEFT_DP, top + PAUSE_TOP_DP).size(pauseSize)) { controller.pause() }
            is PlayPhase.Paused -> Overlay { PausePanel(controller, phase, onExit) }
            is PlayPhase.Blocked -> Overlay {
                Panel {
                    Text(phase.notice.text(), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = { controller.restart() }) { Text(stringResource(R.string.common_try_again)) }
                        OutlinedButton(onClick = {
                            controller.quit()
                            onExit()
                        }) { Text(stringResource(R.string.s5_end)) }
                    }
                }
            }
            else -> Unit
        }
    }
}

private val PAUSE_DP = 48.dp
private val PAUSE_LEFT_DP = 8.dp
private val PAUSE_TOP_DP = 6.dp

/** 左上角暫停鍵，按的範圍 48 dp（design S5〈顯示〉）；Compose 疊在遊玩區上面，節奏點蓋不到 */
@Composable
private fun PauseButton(modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            repeat(2) {
                Box(
                    Modifier
                        .size(width = 5.dp, height = 18.dp)
                        .background(Color(AppTheme.HUD), RoundedCornerShape(2.dp)),
                )
            }
        }
    }
}

/** 畫面停在暫停那一格，蓋一層半透明的暗色；觸控不會穿過去 */
@Composable
private fun Overlay(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun Panel(bottomPadding: Dp = 24.dp, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(AppTheme.BG_BOTTOM),
        modifier = Modifier
            .widthIn(max = 460.dp)
            .border(1.dp, Color(AppTheme.SUBTLE).copy(alpha = 0.3f), RoundedCornerShape(16.dp)),
    ) {
        Column(Modifier.padding(start = 24.dp, top = 24.dp, end = 24.dp, bottom = bottomPadding)) { content() }
    }
}

@Composable
private fun PausePanel(controller: PlayController, phase: PlayPhase.Paused, onExit: () -> Unit) {
    var endArmed by remember { mutableStateOf(false) }
    LaunchedEffect(endArmed) {
        if (endArmed) {
            delay(3_000)
            endArmed = false
        }
    }
    val song = controller.song
    val length = song.rangeEndMs - song.rangeStartMs
    val elapsed = (controller.pausedAtMs - song.rangeStartMs).coerceIn(0.0, length.toDouble()).toLong()
    val summary = controller.game.summary()
    Panel(bottomPadding = 8.dp) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.s6_paused), style = MaterialTheme.typography.titleLarge)
            Text("${clock(elapsed)} / ${clock(length)}", color = Color(AppTheme.SUBTLE))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(song.displayTitle, color = Color(AppTheme.SUBTLE), modifier = Modifier.weight(1f), maxLines = 1)
            Text(stringResource(R.string.common_difficulty, song.difficulty), color = Color(AppTheme.SUBTLE))
        }
        Text(stringResource(R.string.s6_score_combo, String.format(Locale.US, "%07d", summary.score), controller.game.combo()))
        phase.reason?.let {
            Spacer(Modifier.height(8.dp))
            Text("! ${it.text()}", color = Color(AppTheme.ACCENT))
        }
        phase.notice?.let {
            Spacer(Modifier.height(8.dp))
            Text(it.text(), color = Color(AppTheme.GOOD))
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = { controller.resume() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.s6_resume)) }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { controller.restart() }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.s6_restart)) }
            OutlinedButton(
                onClick = {
                    if (endArmed) {
                        controller.quit()
                        onExit()
                    } else {
                        endArmed = true
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(if (endArmed) R.string.s6_end_confirm else R.string.s5_end)) }
        }
        // 「不記成績」寫在「結束」下面，按鈕字才排得進一行；這一行一直排著、沒按時透明，按下去版面不會跳
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.weight(1f))
            Text(
                stringResource(R.string.s6_end_note),
                color = Color(AppTheme.SUBTLE),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier
                    .weight(1f)
                    .alpha(if (endArmed) 1f else 0f)
                    .then(if (endArmed) Modifier else Modifier.clearAndSetSemantics {}),
            )
        }
    }
}

private fun clock(ms: Long): String {
    val seconds = ms / 1000
    return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
}
