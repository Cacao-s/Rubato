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
import com.ruru.rubato.settings.SettingsHost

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
                LaunchedEffect(Unit) { vm.go(Screen.HOME) }
            }
        }
        else -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.safeDrawingPadding()) {
                when (vm.screen) {
                    Screen.HOME -> HomeScreen(vm)
                    Screen.RANGE -> RangeScreen(vm)
                    Screen.GENERATE -> GenerateScreen(vm)
                    Screen.RESULT -> ResultScreen(vm)
                    Screen.SETTINGS -> PrototypeSettingsScreen(vm.settings, vm::updateSettings) { vm.go(Screen.HOME) }
                    Screen.MEASURE -> MeasurementScreen { vm.go(Screen.HOME) }
                    Screen.APP_SETTINGS -> SettingsHost { vm.go(Screen.HOME) }
                    Screen.EDIT -> vm.editor?.let { EditorScreen(it) }
                    Screen.PLAY -> Unit
                }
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

/** 簡化版 S1：試玩原型的入口 */
@Composable
private fun HomeScreen(vm: AppViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> vm.onSongPicked(uri) }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 32.dp, vertical = 24.dp),
    ) {
        Text("Rubato", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.primary)
        Text("試玩原型：玩示範歌曲，或選一首 MP3 產生關卡、玩、看結果，量延遲和效能。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = vm::playDemoSong, enabled = !vm.loadingSong) {
                Text("示範歌曲")
            }
            Button(onClick = { picker.launch(arrayOf("audio/*")) }, enabled = !vm.loadingSong) {
                Text("選 MP3")
            }
            OutlinedButton(onClick = vm::playDemo) { Text("測試譜面（無聲，含畫線）") }
            vm.prepared?.let { song ->
                OutlinedButton(onClick = vm::playPrepared) { Text("再玩「${song.title}」") }
            }
            if (vm.loadingSong) CircularProgressIndicator(Modifier.padding(start = 8.dp))
        }
        vm.message?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = Color(StarTrailTheme.GOOD))
        }
        Spacer(Modifier.height(24.dp))
        Text("原型專用（之後會拿掉或藏起來）", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { vm.go(Screen.APP_SETTINGS) }) { Text(stringResource(R.string.settings_title)) }
            OutlinedButton(onClick = { vm.go(Screen.SETTINGS) }) { Text("試玩設定") }
            OutlinedButton(onClick = { vm.go(Screen.MEASURE) }) { Text("量測") }
            OutlinedButton(onClick = vm::openEditorDebug) { Text("修改關卡（除錯）") }
        }
        Spacer(Modifier.width(1.dp))
    }
}
