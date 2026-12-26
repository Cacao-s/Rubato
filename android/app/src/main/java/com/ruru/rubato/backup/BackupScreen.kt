package com.ruru.rubato.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.library.BottomNotice
import com.ruru.rubato.play.AppTheme
import com.ruru.rubato.settings.ScrollHintColumn
import com.ruru.rubato.ui.Button
import com.ruru.rubato.ui.OutlinedButton
import com.ruru.rubato.ui.PageHeader
import com.ruru.rubato.ui.TextButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val clockFormat get() = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

private fun formatTime(ms: Long): String = clockFormat.format(Date(ms))

/** S13 備份與還原（design S13）：左邊匯出，右邊從備份還原。從 S9 進來 */
@Composable
fun BackupScreen(model: BackupModel, onBack: () -> Unit) {
    LaunchedEffect(Unit) { model.load() }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME)) { uri -> model.export(uri) }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME), model::chooseAutoBackup)
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> model.pick(uri) }

    // 結果提示浮在右下角，幾秒後自己消失（design〈共通版面〉），不佔版面、不蓋住左邊的「匯出」
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
            PageHeader(stringResource(R.string.s13_title), onBack)
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                ScrollHintColumn(Modifier.weight(1f).fillMaxHeight()) {
                    AutoBackupSection(model.auto, enabled = !model.busy, onChoose = { chooser.launch(AutoBackup.suggestedName()) })
                    Spacer(Modifier.height(24.dp))
                    Text(stringResource(R.string.s13_export_title), style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(8.dp))
                    val count = model.gameCount
                    Text(
                        when {
                            count == null -> ""
                            count == 0 -> stringResource(R.string.s13_export_body_empty)
                            else -> stringResource(R.string.s13_export_body, count)
                        },
                    )
                    Text(stringResource(R.string.s13_export_excludes), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        model.lastExport?.let { stringResource(R.string.s13_last_export, formatTime(it)) } ?: stringResource(R.string.s13_never_exported),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { exporter.launch(defaultBackupName()) }, enabled = !model.busy) { Text(stringResource(R.string.s13_export_button)) }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.s13_restore_title), style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.s13_restore_body))
                    val count = model.gameCount
                    if (count != null && count > 0) Text(stringResource(R.string.s13_restore_replaces, count))
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        OutlinedButton(onClick = { opener.launch(arrayOf("*/*")) }, enabled = !model.busy) { Text(stringResource(R.string.s13_pick_backup)) }
                        if (model.busy) CircularProgressIndicator(Modifier.padding(start = 12.dp).height(24.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
        BottomNotice(model.notice, end = true, onDismiss = model::dismissNotice)
    }

    model.candidate?.let { picked ->
        val current = model.gameCount ?: 0
        AlertDialog(
            onDismissRequest = model::cancelRestore,
            title = { Text(stringResource(R.string.s13_confirm_title)) },
            text = {
                Column {
                    Text(
                        picked.exportedAt?.let { stringResource(R.string.s13_confirm_backup, picked.gameCount, formatTime(it)) }
                            ?: stringResource(R.string.s13_confirm_backup_unknown, picked.gameCount),
                    )
                    Text(stringResource(R.string.s13_confirm_current, current))
                }
            },
            dismissButton = {
                TextButton(onClick = model::cancelRestore, enabled = !model.busy) { Text(stringResource(R.string.common_cancel)) }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { exporter.launch(defaultBackupName()) }, enabled = !model.busy) {
                        Text(stringResource(R.string.s13_export_first))
                    }
                    TextButton(onClick = model::restore, enabled = !model.busy) { Text(stringResource(R.string.s13_restore_button)) }
                }
            },
        )
    }
}

@Composable
private fun AutoBackupSection(auto: AutoBackup, enabled: Boolean, onChoose: () -> Unit) {
    Text(stringResource(R.string.s13_auto_title), style = MaterialTheme.typography.titleLarge)
    Spacer(Modifier.height(8.dp))
    if (auto.status == AutoBackup.Status.OFF) {
        Text(stringResource(R.string.s13_auto_pick))
        Spacer(Modifier.height(12.dp))
        OutlinedButton(onClick = onChoose, enabled = enabled) { Text(stringResource(R.string.s13_auto_choose)) }
        return
    }
    auto.fileName?.let { Text(stringResource(R.string.s13_auto_on, it)) }
    Spacer(Modifier.height(8.dp))
    val savedAt = auto.savedAt
    val (status, problem) = when (auto.status) {
        AutoBackup.Status.LOST -> stringResource(R.string.s13_auto_lost) to true
        AutoBackup.Status.FAILED -> stringResource(R.string.s13_auto_failed) to true
        else -> savedAt?.let { stringResource(R.string.s13_auto_saved, formatTime(it)) }.orEmpty() to false
    }
    Text(status, color = if (problem) Color(AppTheme.GOOD) else MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onChoose, enabled = enabled) { Text(stringResource(R.string.s13_auto_change)) }
        TextButton(onClick = auto::stop, enabled = enabled) { Text(stringResource(R.string.s13_auto_stop)) }
    }
}

private const val BACKUP_MIME = "application/octet-stream"

/** 預設檔名 `Rubato-backup-YYYYMMDD.rubatobackup`（M-23） */
internal fun defaultBackupName(nowMs: Long = System.currentTimeMillis()): String =
    "Rubato-backup-" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(nowMs)) + ".rubatobackup"
