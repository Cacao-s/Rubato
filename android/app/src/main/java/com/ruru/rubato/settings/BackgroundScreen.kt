package com.ruru.rubato.settings

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.core.chart.Chart
import com.ruru.rubato.core.chart.Density
import com.ruru.rubato.core.chart.HoldNote
import com.ruru.rubato.core.chart.LineNote
import com.ruru.rubato.core.chart.LinePoint
import com.ruru.rubato.core.chart.Sweep
import com.ruru.rubato.core.chart.SweepDirection
import com.ruru.rubato.core.chart.TapNote
import com.ruru.rubato.core.chart.Timing
import com.ruru.rubato.core.geometry.Geometry
import com.ruru.rubato.core.judge.JudgeConfig
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.play.PlayGame
import com.ruru.rubato.play.PlayLayout
import com.ruru.rubato.play.PlayPicture
import com.ruru.rubato.play.PlayRenderer
import com.ruru.rubato.play.PlayScene
import com.ruru.rubato.ui.Button
import com.ruru.rubato.ui.OutlinedButton
import com.ruru.rubato.ui.PageHeader
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** S19 遊戲背景：左邊是遊玩畫面的樣子，右邊選圖、變暗、模糊 */
@Composable
fun BackgroundScreen(model: BackgroundModel, state: SettingsState, onBack: () -> Unit) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) model.choose { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
    }
    DisposableEffect(model) {
        model.loadPreview()
        onDispose(model::forgetFailure)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
        PageHeader(stringResource(R.string.settings_background), onBack)
        Row(Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Preview(model.preview, state.game.background, model.busy, Modifier.weight(1f))
            ScrollHintColumn(Modifier.weight(1f).fillMaxHeight()) {
                Controls(model, state, Modifier.alpha(if (model.loaded) 1f else 0f)) { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
            }
        }
    }
}

@Composable
private fun Controls(model: BackgroundModel, state: SettingsState, modifier: Modifier, onPick: () -> Unit) {
    val settings = state.game.background
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (model.preview == null) {
            Text(stringResource(R.string.s19_intro))
        } else {
            SwitchRow(stringResource(R.string.s19_use), settings.on) { state.setBackground(settings.copy(on = it)) }
            Column(Modifier.alpha(if (settings.on) 1f else 0.4f)) {
                PercentRow(stringResource(if (AppTheme.colors.bright) R.string.s19_lighten else R.string.s19_darken), settings.dim, MAX_DIM, settings.on) {
                    state.setBackground(settings.copy(dim = it))
                }
                PercentRow(stringResource(R.string.s19_blur), settings.blur, MAX_BLUR, settings.on) { state.setBackground(settings.copy(blur = it)) }
            }
        }
        if (model.failed) Text(stringResource(R.string.s19_failed), color = MaterialTheme.colorScheme.error)
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (model.preview == null) {
                Button(onClick = onPick, enabled = !model.busy) { Text(stringResource(R.string.s19_pick)) }
            } else {
                OutlinedButton(onClick = onPick, enabled = !model.busy) { Text(stringResource(R.string.s19_change)) }
                OutlinedButton(onClick = { model.remove() }, enabled = !model.busy) { Text(stringResource(R.string.s19_remove)) }
            }
        }
    }
}

@Composable
private fun PercentRow(label: String, value: Int, max: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.widthIn(min = 56.dp).clearAndSetSemantics { })
        Slider(
            value = value.toFloat(),
            onValueChange = {
                val next = (it / STEP).roundToInt() * STEP
                if (next != value) onChange(next)
            },
            modifier = Modifier.weight(1f).semantics {
                contentDescription = label
                stateDescription = "$value%"
            },
            enabled = enabled,
            valueRange = 0f..max.toFloat(),
        )
        Text("$value%", Modifier.widthIn(min = 48.dp).clearAndSetSemantics { }, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
    }
}

@Composable
private fun Preview(picture: Bitmap?, settings: BackgroundSettings, busy: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val screen = LocalConfiguration.current
    val theme = AppTheme.colors
    val shape = RoundedCornerShape(18.dp)
    val art by produceState<Bitmap?>(null, theme.id) { value = withContext(Dispatchers.IO) { AppTheme.loadBackground(context, theme.id) } }
    val blurred by produceState<Bitmap?>(null, picture, settings.blur) {
        value = picture?.let { withContext(Dispatchers.Default) { PictureCodec.blurred(it, settings.blur) } }
    }
    val shown = blurred?.takeIf { settings.on }
    val renderer = remember(theme.id, art, shown, settings.dim) {
        PlayRenderer(art, AppTheme.typeface(context), shown?.let { PlayPicture(it, settings.dim / 100f) })
    }
    val scene = remember { sampleScene() }
    val label = stringResource(R.string.s19_preview)
    Box(
        modifier
            .aspectRatio((screen.screenWidthDp.toFloat() / screen.screenHeightDp).coerceIn(4 / 3f, 2.2f))
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.onBackground.copy(alpha = 0.12f), shape)
            .clearAndSetSemantics { contentDescription = label }
            .drawWithCache {
                val layout = PlayLayout.fit(size.width.roundToInt(), size.height.roundToInt())
                onDrawBehind { drawIntoCanvas { renderer.draw(it.nativeCanvas, layout, scene) } }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (busy) CircularProgressIndicator(Modifier.background(MaterialTheme.colorScheme.background, CircleShape).padding(16.dp).size(32.dp))
    }
}

/** 停住的一格：判定線往下掃到一半，三種節奏點都看得到 */
private fun sampleScene(): PlayScene {
    val passMs = 2_000L
    fun at(y: Double) = (passMs * (y - Geometry.Y_TOP) / (Geometry.Y_BOT - Geometry.Y_TOP)).roundToInt().toLong()
    val now = at(0.42)
    val end = passMs * 2
    val chart = Chart(
        geometryVersion = Geometry.VERSION,
        timing = Timing(120.0, false, emptyList(), emptyList()),
        sweep = Sweep(passMs, 0, Geometry.Y_TOP, Geometry.Y_BOT, SweepDirection.DOWN),
        density = Density(1.0, 0),
        analyzed = emptyList(),
        notes = listOf(
            TapNote(now, 0.2),
            HoldNote(now, 0.45, at(0.68) - now),
            LineNote(now, 0.7, listOf(LinePoint(at(0.72), 0.84))),
            TapNote(at(0.66), 0.32),
        ),
    )
    return PlayScene(PlayGame(chart, 0, end, JudgeConfig(), Geometry.DEFAULT_T_PRE, 0.0), silent = false).apply {
        displayMs = now.toDouble()
        game.snapshot(frame, displayMs)
        frame.score = 962_340
    }
}

private const val STEP = 5
private const val MAX_DIM = 90
private const val MAX_BLUR = 100
