package com.ruru.rubato.settings

import android.content.Context
import android.media.AudioManager
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.ruru.rubato.R
import com.ruru.rubato.audio.AudioInterruptionMonitor
import com.ruru.rubato.core.calibration.CalibrationEntry
import com.ruru.rubato.core.calibration.CalibrationParams
import com.ruru.rubato.core.calibration.CalibrationResult
import com.ruru.rubato.core.calibration.CalibrationTrack
import com.ruru.rubato.core.calibration.DefaultLatency
import com.ruru.rubato.core.calibration.estimateOffset
import com.ruru.rubato.core.calibration.matchTapsToBeats
import com.ruru.rubato.core.calibration.stepOffset
import com.ruru.rubato.ui.PageHeader
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private sealed interface CalibrationPhase {
    data class Idle(val error: CalibrationError?) : CalibrationPhase
    data object Running : CalibrationPhase
    data class Measured(val offsetMs: Int) : CalibrationPhase
}

private enum class CalibrationError(val messageRes: Int) {
    SCATTERED(R.string.calibration_error_scattered),
    SILENT(R.string.calibration_error_silent),
    DEVICE_CHANGED(R.string.calibration_error_device_changed),
    INTERRUPTED(R.string.calibration_error_interrupted),
}

/**
 * S10 延遲校正（D-36、D-63、design S10）：跟著節拍點 12 下，前 4 下不算、取中位數，存成這個輸出裝置的校正值。
 * [fromStart] 是從 S14（第一次用這個裝置）進來：標題不同、可以「跳過」（[onSkip]）、存好呼叫 [onDone] 直接回去開始。
 */
@Composable
fun CalibrationScreen(state: SettingsState, fromStart: Boolean, onDone: () -> Unit, onSkip: (() -> Unit)?) {
    val context = LocalContext.current
    var phase by remember { mutableStateOf<CalibrationPhase>(CalibrationPhase.Idle(null)) }
    var tapCount by remember { mutableIntStateOf(0) }
    var device by remember { mutableStateOf(state.output) }
    val tapsMs = remember { ArrayList<Double>() }
    var run by remember { mutableStateOf<CalibrationRun?>(null) }

    fun abort(error: CalibrationError?) {
        run?.release()
        run = null
        tapsMs.clear()
        tapCount = 0
        phase = CalibrationPhase.Idle(error)
        state.refreshOutput()
        device = state.output
    }

    fun finish() {
        val used = run ?: return
        used.release()
        run = null
        val diffs = matchTapsToBeats(tapsMs.toList(), CalibrationTrack.beatTimesMs)
        when (val result = estimateOffset(diffs)) {
            is CalibrationResult.Success -> phase = CalibrationPhase.Measured(result.offsetMs)
            CalibrationResult.TooScattered, CalibrationResult.NotEnoughTaps -> abort(CalibrationError.SCATTERED)
        }
    }

    fun begin() {
        state.refreshOutput()
        device = state.output
        tapsMs.clear()
        tapCount = 0
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
            phase = CalibrationPhase.Idle(CalibrationError.SILENT)
            return
        }
        val started = CalibrationRun(context) { reason ->
            abort(
                if (reason == AudioInterruptionMonitor.Reason.OUTPUT_CHANGED || reason == AudioInterruptionMonitor.Reason.BECOMING_NOISY) {
                    CalibrationError.DEVICE_CHANGED
                } else {
                    CalibrationError.INTERRUPTED
                },
            )
        }
        if (!started.start()) {
            started.release()
            phase = CalibrationPhase.Idle(CalibrationError.INTERRUPTED)
            return
        }
        run = started
        phase = CalibrationPhase.Running
    }

    DisposableEffect(Unit) {
        val owner = context as? LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && run != null) abort(CalibrationError.INTERRUPTED)
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
            run?.release()
            run = null
        }
    }

    // 節拍播完還沒點滿 12 下，就用點到的算
    LaunchedEffect(phase) {
        if (phase != CalibrationPhase.Running) return@LaunchedEffect
        val endMs = CalibrationTrack.lengthUs / 1000.0
        while (isActive) {
            delay(100)
            val active = run ?: return@LaunchedEffect
            if (active.isClockLocked && active.songTimeMs(System.nanoTime()) > endMs) {
                finish()
                return@LaunchedEffect
            }
        }
    }

    val title = if (fromStart) R.string.calibration_title_start else R.string.calibration_title
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
        PageHeader(stringResource(title), if (phase == CalibrationPhase.Running) null else onDone)
        val entry = device?.let { state.calibrationEntry(it) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.calibration_output, outputLabel(device)))
            Text(
                if (entry != null) {
                    stringResource(R.string.calibration_current, formatOffset(entry.offsetMs))
                } else {
                    stringResource(R.string.calibration_not_yet)
                },
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (phase == CalibrationPhase.Running) {
                TouchSurface(Modifier.fillMaxSize()) { event ->
                    val active = run ?: return@TouchSurface
                    if (event.actionMasked != MotionEvent.ACTION_DOWN && event.actionMasked != MotionEvent.ACTION_POINTER_DOWN) return@TouchSurface
                    if (!active.isClockLocked || tapCount >= CalibrationParams.TAP_COUNT) return@TouchSurface
                    tapsMs += active.songTimeMs(event.eventNanos())
                    tapCount = tapsMs.size
                    if (tapCount >= CalibrationParams.TAP_COUNT) finish()
                }
            }
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(if (phase == CalibrationPhase.Running) R.string.calibration_tap_along else R.string.calibration_wear),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(16.dp))
                Dots(tapCount)
                Text(
                    stringResource(R.string.calibration_warmup, CalibrationParams.WARMUP_TAPS),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Spacer(Modifier.height(16.dp))
                when (val p = phase) {
                    is CalibrationPhase.Idle -> {
                        p.error?.let { Text(stringResource(it.messageRes), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(onClick = ::begin, enabled = device != null) { Text(stringResource(R.string.calibration_start)) }
                            if (onSkip != null) TextButton(onClick = onSkip) { Text(stringResource(R.string.calibration_skip)) }
                        }
                    }
                    CalibrationPhase.Running -> Unit
                    is CalibrationPhase.Measured -> {
                        val before = entry?.offsetMs
                        Text(
                            if (before != null) {
                                stringResource(R.string.calibration_measured_before, formatOffset(p.offsetMs), formatOffset(before))
                            } else {
                                stringResource(R.string.calibration_measured, formatOffset(p.offsetMs))
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = {
                                tapsMs.clear()
                                tapCount = 0
                                phase = CalibrationPhase.Idle(null)
                            }) { Text(stringResource(R.string.calibration_retry)) }
                            Button(onClick = {
                                device?.let { state.saveCalibration(it, p.offsetMs, CalibrationEntry.BY_TAP) }
                                onDone()
                            }) { Text(stringResource(R.string.calibration_save)) }
                        }
                    }
                }
            }
        }

        if (phase !is CalibrationPhase.Running) ManualAdjust(state, device)
    }
}

@Composable
private fun Dots(filled: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until CalibrationParams.TAP_COUNT) {
            val color = if (i < filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
            Box(Modifier.size(18.dp).clip(CircleShape).background(color))
        }
    }
}

/** 手動微調：「－」「＋」每次 5 ms，長按連續加減，改了馬上存（design S10） */
@Composable
private fun ManualAdjust(state: SettingsState, device: com.ruru.rubato.core.audio.OutputDevice?) {
    if (device == null) return
    val entry = state.calibrationEntry(device)
    val value = entry?.offsetMs ?: DefaultLatency.forKind(device.kind)
    val latest by rememberUpdatedState(value)
    val apply = { steps: Int -> state.saveCalibration(device, stepOffset(latest, steps), CalibrationEntry.BY_MANUAL) }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.calibration_manual))
            RepeatButton("−") { apply(-1) }
            Text(stringResource(R.string.offset_ms, formatOffset(value)), style = MaterialTheme.typography.titleMedium)
            RepeatButton("＋") { apply(1) }
        }
        Text(
            stringResource(R.string.calibration_manual_hint, CalibrationParams.OFFSET_STEP_MS),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 按一下動一格，按住不放過一會兒開始連續動 */
@Composable
private fun RepeatButton(label: String, onStep: () -> Unit) {
    val scope = rememberCoroutineScope()
    val step by rememberUpdatedState(onStep)
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        step()
                        val job = scope.launch {
                            delay(450)
                            while (isActive) {
                                step()
                                delay(70)
                            }
                        }
                        tryAwaitRelease()
                        job.cancel()
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.titleLarge)
    }
}
