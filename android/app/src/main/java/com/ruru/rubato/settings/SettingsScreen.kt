package com.ruru.rubato.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.backup.BackupModel
import com.ruru.rubato.backup.BackupScreen
import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.library.BottomNotice
import com.ruru.rubato.library.Notice
import com.ruru.rubato.library.speedText
import com.ruru.rubato.ui.OutlinedButton
import com.ruru.rubato.ui.PageHeader

/** 設定相關的頁面（S9 往下走的 S10、S11、S13、S15、S17、S19） */
enum class SettingsPage { MAIN, BACKGROUND, CALIBRATE, TOUCH_TEST, HOW_TO_PLAY, ABOUT, BACKUP }

/**
 * S9 設定和它進得去的畫面。頁面狀態放在這裡，不動 App 的導覽；從 S9 離開時呼叫 [onExit]。
 * 換語言時 Activity 會重建，頁面用 `rememberSaveable` 留住。
 */
@Composable
fun SettingsHost(state: SettingsState, start: SettingsPage, background: BackgroundModel, backup: BackupModel, notice: Notice?, onDismissNotice: (Notice) -> Unit, onRestoreDemo: (() -> Unit)?, onExit: () -> Unit) {
    var page by rememberSaveable { mutableStateOf(start) }
    val back = { if (page == start) onExit() else page = start }
    when (page) {
        SettingsPage.MAIN -> Box(Modifier.fillMaxSize()) {
            SettingsScreen(
                state = state,
                onBack = onExit,
                onRestoreDemo = onRestoreDemo,
                onOpen = {
                    if (it == SettingsPage.BACKUP) backup.open()
                    page = it
                },
            )
            BottomNotice(notice, end = true, onDismiss = onDismissNotice)
        }
        SettingsPage.BACKGROUND -> BackgroundScreen(background, state, onBack = back)
        SettingsPage.CALIBRATE -> CalibrationScreen(state = state, fromStart = false, onDone = back, onSkip = null)
        SettingsPage.TOUCH_TEST -> TouchTestScreen(state = state, onDone = back)
        SettingsPage.HOW_TO_PLAY -> HowToPlayScreen(
            confirmLabel = stringResource(R.string.how_to_confirm),
            onConfirm = {
                state.markTutorialSeen()
                back()
            },
            onBack = back,
        )
        SettingsPage.ABOUT -> AboutScreen(onBack = back)
        SettingsPage.BACKUP -> BackupScreen(backup, onBack = back)
    }
}

/** S9 設定：左邊「遊戲」（跟著備份），右邊「這台手機」（不跟著備份）（design S9） */
@Composable
fun SettingsScreen(state: SettingsState, onBack: () -> Unit, onRestoreDemo: (() -> Unit)?, onOpen: (SettingsPage) -> Unit) {
    LaunchedEffect(Unit) { state.refreshOutput() }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
        PageHeader(stringResource(R.string.settings_title), onBack)
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            ScrollHintColumn(Modifier.weight(1f).fillMaxHeight()) { GameColumn(state, onOpen, onRestoreDemo) }
            ScrollHintColumn(Modifier.weight(1f).fillMaxHeight()) { PhoneColumn(state, onOpen) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onOpen(SettingsPage.BACKUP) }) { Text(stringResource(R.string.settings_backup), maxLines = 1) }
            OutlinedButton(onClick = { onOpen(SettingsPage.HOW_TO_PLAY) }) { Text(stringResource(R.string.settings_how_to_play), maxLines = 1) }
            OutlinedButton(onClick = { onOpen(SettingsPage.ABOUT) }) { Text(stringResource(R.string.settings_about), maxLines = 1) }
        }
    }
}

@Composable
private fun GameColumn(state: SettingsState, onOpen: (SettingsPage) -> Unit, onRestoreDemo: (() -> Unit)?) {
    val game = state.game
    Text(
        stringResource(R.string.settings_game_title),
        style = MaterialTheme.typography.titleLarge,
    )

    SectionTitle(stringResource(R.string.settings_language))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LanguageChip(R.string.language_system, game.language == AppLanguage.SYSTEM) { state.setLanguage(AppLanguage.SYSTEM) }
        LanguageChip(R.string.language_zh_hant, game.language == AppLanguage.ZH_HANT) { state.setLanguage(AppLanguage.ZH_HANT) }
        LanguageChip(R.string.language_en, game.language == AppLanguage.EN) { state.setLanguage(AppLanguage.EN) }
    }

    SectionTitle(stringResource(R.string.settings_theme))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (option in AppThemes.all) {
            ThemeThumbnail(option, selected = option.id == state.theme.id) { state.setTheme(option.id) }
        }
    }

    DisclosureRow(stringResource(R.string.settings_background), stringResource(if (game.background.on) R.string.background_own else R.string.background_theme)) {
        onOpen(SettingsPage.BACKGROUND)
    }

    SectionTitle(stringResource(R.string.settings_speed))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (speed in PlaySpeed.entries) {
            FilterChip(selected = game.speed == speed, onClick = { state.setSpeed(speed) }, label = { Text(speedText(speed)) })
        }
    }

    Spacer(Modifier.height(8.dp))
    SwitchRow(stringResource(R.string.settings_hit_sound), game.hitSound, state::setHitSound)
    SwitchRow(stringResource(R.string.settings_hit_sound_bluetooth), game.hitSoundBluetooth, state::setHitSoundBluetooth)
    if (state.canVibrate) SwitchRow(stringResource(R.string.settings_haptic), game.haptic, state::setHaptic)
    SwitchRow(stringResource(R.string.settings_ui_sound), game.uiSound, state::setUiSound)
    if (onRestoreDemo != null) OutlinedButton(onClick = onRestoreDemo) { Text(stringResource(R.string.settings_restore_demo)) }
}

@Composable
private fun PhoneColumn(state: SettingsState, onOpen: (SettingsPage) -> Unit) {
    Text(
        stringResource(R.string.settings_device_title),
        style = MaterialTheme.typography.titleLarge,
    )

    SectionTitle(stringResource(R.string.settings_calibration))
    val output = state.output
    val entry = output?.let { state.calibrationEntry(it) }
    ValueRow(
        value = if (entry != null) {
            stringResource(R.string.calibration_value, outputLabel(output), formatOffset(entry.offsetMs))
        } else {
            stringResource(R.string.calibration_none, outputLabel(output))
        },
        buttonLabel = stringResource(R.string.settings_calibrate_button),
        enabled = output != null,
        onClick = { onOpen(SettingsPage.CALIBRATE) },
    )

    SectionTitle(stringResource(R.string.settings_touch))
    val touchMax = state.touchMax
    ValueRow(
        value = if (touchMax != null) stringResource(R.string.touch_value, touchMax) else stringResource(R.string.touch_none),
        buttonLabel = stringResource(R.string.settings_touch_button),
        enabled = true,
        onClick = { onOpen(SettingsPage.TOUCH_TEST) },
    )

    if (state.showsRefreshChoice) {
        SectionTitle(stringResource(R.string.settings_refresh))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = state.refresh == RefreshChoice.MAX,
                onClick = { state.chooseRefresh(RefreshChoice.MAX) },
                label = { Text(stringResource(R.string.refresh_max, state.maxRefreshRate.toInt())) },
            )
            FilterChip(
                selected = state.refresh == RefreshChoice.SAVER,
                onClick = { state.chooseRefresh(RefreshChoice.SAVER) },
                label = { Text(stringResource(R.string.refresh_saver)) },
            )
        }
    }
}

@Composable
private fun LanguageChip(labelRes: Int, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(stringResource(labelRes)) })
}

@Composable
private fun ValueRow(value: String, buttonLabel: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(value, Modifier.weight(1f).padding(end = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = onClick, enabled = enabled) { Text(buttonLabel) }
    }
}

/**
 * 主題縮圖：背景加三種節奏點的樣本（design S9），點縮圖或名稱馬上套用。
 * 名稱放在縮圖右邊，矮螢幕（Pixel 4）剛打開就看得到，不用捲動。
 */
@Composable
private fun ThemeThumbnail(option: ThemeOption, selected: Boolean, onClick: () -> Unit) {
    val border = if (selected) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    val background = rememberThemeBackground(option)
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            border = border,
            modifier = Modifier.size(width = 80.dp, height = 44.dp),
        ) {
            background?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            Canvas(Modifier.fillMaxSize()) {
                if (background == null) drawRect(Brush.verticalGradient(listOf(Color(option.backgroundTop), Color(option.backgroundBottom))))
                val r = size.height * 0.12f
                drawCircle(Color(option.tap), r, Offset(size.width * 0.2f, size.height * 0.35f))
                drawLine(Color(option.hold), Offset(size.width * 0.5f, size.height * 0.2f), Offset(size.width * 0.5f, size.height * 0.8f), strokeWidth = r * 1.4f)
                drawLine(Color(option.line), Offset(size.width * 0.72f, size.height * 0.75f), Offset(size.width * 0.9f, size.height * 0.25f), strokeWidth = r * 0.7f)
                drawCircle(Color(option.line), r, Offset(size.width * 0.72f, size.height * 0.75f))
            }
        }
        Text(stringResource(option.nameRes), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 8.dp))
    }
}
