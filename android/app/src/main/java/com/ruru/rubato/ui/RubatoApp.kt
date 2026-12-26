package com.ruru.rubato.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.SideEffect
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.create.GenerateScreen
import com.ruru.rubato.create.RangeScreen
import com.ruru.rubato.edit.EditorScreen
import com.ruru.rubato.play.PlayScreen
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.prototype.MeasurementScreen
import com.ruru.rubato.prototype.PrototypeSettingsScreen
import com.ruru.rubato.library.GamesScreen
import com.ruru.rubato.library.RecordsScreen
import com.ruru.rubato.library.SongMismatchDialog
import com.ruru.rubato.library.SongPickScreen
import com.ruru.rubato.share.ImportScreen
import com.ruru.rubato.share.ShareDialog
import com.ruru.rubato.prepare.PrepareAlert
import com.ruru.rubato.prepare.PrepareScreen
import com.ruru.rubato.settings.CalibrationScreen
import com.ruru.rubato.settings.HowToPlayScreen
import com.ruru.rubato.settings.SettingsHost
import com.ruru.rubato.settings.TouchTestScreen

/** 目前主題的一般畫面配色（design-style 各主題的〈配色〉）；Material 3 只當元件底（D-18），選了主題馬上跟著換 */
@Composable
fun RubatoTheme(content: @Composable () -> Unit) {
    val theme = AppTheme.colors
    val activity = LocalActivity.current as? ComponentActivity
    SideEffect {
        val transparent = android.graphics.Color.TRANSPARENT
        activity?.enableEdgeToEdge(
            statusBarStyle = if (theme.bright) SystemBarStyle.light(transparent, transparent) else SystemBarStyle.dark(transparent),
            navigationBarStyle = if (theme.bright) SystemBarStyle.light(transparent, transparent) else SystemBarStyle.dark(transparent),
        )
    }
    val primary = Color(theme.accent)
    val onPrimary = Color(theme.onAccent)
    val secondary = Color(theme.hold)
    val background = Color(theme.bgTop)
    val onBackground = Color(theme.hud)
    val surfaceVariant = Color(theme.bgBottom)
    val onSurfaceVariant = Color(theme.subtle)
    val selected = primary.copy(alpha = 0.28f).compositeOver(background)
    val colorScheme = if (theme.bright) {
        lightColorScheme(
            primary = primary, onPrimary = onPrimary, secondary = secondary,
            background = background, onBackground = onBackground, surface = background, onSurface = onBackground,
            surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant, outline = onSurfaceVariant,
            surfaceContainer = surfaceVariant, surfaceContainerHigh = surfaceVariant,
            secondaryContainer = selected, onSecondaryContainer = onBackground,
        )
    } else {
        darkColorScheme(
            primary = primary, onPrimary = onPrimary, secondary = secondary,
            background = background, onBackground = onBackground, surface = background, onSurface = onBackground,
            surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant, outline = onSurfaceVariant,
            surfaceContainer = surfaceVariant, surfaceContainerHigh = surfaceVariant,
            secondaryContainer = selected, onSecondaryContainer = onBackground,
        )
    }
    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RubatoApp(vm: AppViewModel) {
    when (vm.screen) {
        Screen.PLAY -> {
            val controller = vm.play
            if (controller != null) {
                PlayScreen(controller, onCalibrate = vm::openCalibration, onExit = vm::exitPlay)
            } else {
                LaunchedEffect(Unit) { vm.go(Screen.GAMES) }
            }
        }
        else -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).union(WindowInsets.ime))) {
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
                    Screen.CALIBRATE -> {
                        val asked = vm.play == null && vm.prepare?.alerts?.firstOrNull() is PrepareAlert.Uncalibrated
                        CalibrationScreen(
                            state = vm.settingsState,
                            fromStart = asked,
                            onDone = vm::leaveCalibration,
                            onSkip = if (asked) ({ vm.skipCalibration(); vm.leaveCalibration() }) else null,
                        )
                    }
                    Screen.TOUCH_TEST -> TouchTestScreen(state = vm.settingsState, onDone = vm::backToPrepare)
                    Screen.RANGE -> RangeScreen(vm)
                    Screen.GENERATE -> GenerateScreen(vm)
                    Screen.RESULT -> ResultScreen(vm)
                    Screen.SETTINGS -> PrototypeSettingsScreen(vm.settings, vm::updateSettings) { vm.go(Screen.GAMES) }
                    Screen.MEASURE -> MeasurementScreen { vm.go(Screen.GAMES) }
                    Screen.APP_SETTINGS -> SettingsHost(
                        state = vm.settingsState,
                        start = vm.settingsStart,
                        background = vm.background,
                        backup = vm.backup,
                        notice = vm.message,
                        onDismissNotice = vm::dismissMessage,
                        onRestoreDemo = if (vm.canRestoreDemo) vm::restoreDemoSong else null,
                    ) { vm.go(Screen.GAMES) }
                    Screen.RECORDS -> vm.records?.let { records ->
                        RecordsScreen(records, onStart = { vm.openPrepare(records.game.id) }, onRetry = vm::reloadRecords, onBack = { vm.go(Screen.GAMES) })
                    }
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
