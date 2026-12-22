package com.ruru.rubato.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.create.GenerateScreen
import com.ruru.rubato.create.RangeScreen
import com.ruru.rubato.edit.EditorScreen
import com.ruru.rubato.play.PlayScreen
import com.ruru.rubato.play.StarTrailTheme
import com.ruru.rubato.prototype.MeasurementScreen
import com.ruru.rubato.prototype.PrototypeSettingsScreen
import com.ruru.rubato.library.GamesScreen
import com.ruru.rubato.library.SongMismatchDialog
import com.ruru.rubato.library.SongPickScreen
import com.ruru.rubato.share.ImportScreen
import com.ruru.rubato.share.ShareDialog
import com.ruru.rubato.prepare.PrepareScreen
import com.ruru.rubato.settings.CalibrationScreen
import com.ruru.rubato.settings.HowToPlayScreen
import com.ruru.rubato.settings.SettingsHost
import com.ruru.rubato.settings.TouchTestScreen

/** 「星軌夜」的一般畫面配色（design-style〈方向 B〉）；Material 3 只當元件底（D-18） */
@Composable
fun RubatoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(StarTrailTheme.ACCENT),
            onPrimary = Color(StarTrailTheme.BG_TOP),
            secondary = Color(StarTrailTheme.HOLD),
            background = Color(StarTrailTheme.BG_TOP),
            onBackground = Color(StarTrailTheme.HUD),
            surface = Color(StarTrailTheme.BG_TOP),
            onSurface = Color(StarTrailTheme.HUD),
            surfaceVariant = Color(StarTrailTheme.BG_BOTTOM),
            onSurfaceVariant = Color(StarTrailTheme.SUBTLE),
            outline = Color(StarTrailTheme.SUBTLE),
        ),
        content = content,
    )
}

@Composable
fun RubatoApp(vm: AppViewModel) {
    when (vm.screen) {
        Screen.PLAY -> {
            val controller = vm.play
            if (controller != null) {
                PlayScreen(controller, onExit = vm::exitPlay)
            } else {
                LaunchedEffect(Unit) { vm.go(Screen.GAMES) }
            }
        }
        else -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.safeDrawingPadding()) {
                when (vm.screen) {
                    Screen.GAMES -> GamesScreen(vm)
                    Screen.SONG_PICK -> SongPickScreen(vm)
                    Screen.IMPORT_LEVEL -> ImportScreen(vm)
                    Screen.PREPARE -> PrepareScreen(vm)
                    Screen.HOW_TO -> HowToPlayScreen(
                        confirmLabel = stringResource(R.string.how_to_confirm_start),
                        onConfirm = vm::tutorialDone,
                        onBack = { vm.go(Screen.GAMES) },
                    )
                    Screen.CALIBRATE -> CalibrationScreen(
                        state = vm.settingsState,
                        fromStart = true,
                        onDone = vm::backToPrepare,
                        onSkip = { vm.skipCalibration(); vm.backToPrepare() },
                    )
                    Screen.TOUCH_TEST -> TouchTestScreen(state = vm.settingsState, onDone = vm::backToPrepare)
                    Screen.RANGE -> RangeScreen(vm)
                    Screen.GENERATE -> GenerateScreen(vm)
                    Screen.RESULT -> ResultScreen(vm)
                    Screen.SETTINGS -> PrototypeSettingsScreen(vm.settings, vm::updateSettings) { vm.go(Screen.GAMES) }
                    Screen.MEASURE -> MeasurementScreen { vm.go(Screen.GAMES) }
                    Screen.APP_SETTINGS -> SettingsHost { vm.go(Screen.GAMES) }
                    Screen.EDIT -> vm.editor?.let { EditorScreen(it) }
                    Screen.PLAY -> Unit
                }
                SongMismatchDialog(vm)
                ShareDialog(vm)
            }
        }
    }
}

/** 頁首：左邊「←」和標題（design〈共通版面〉） */
@Composable
fun PageHeader(title: String, onBack: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            TextButton(onClick = onBack) { Text("←", style = MaterialTheme.typography.titleLarge) }
            BackHandler(onBack = onBack)
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}
