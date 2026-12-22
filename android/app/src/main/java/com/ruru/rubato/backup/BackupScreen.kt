package com.ruru.rubato.backup

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ruru.rubato.R
import com.ruru.rubato.db.GameRepository
import com.ruru.rubato.db.RubatoDb
import com.ruru.rubato.library.BottomNotice
import com.ruru.rubato.library.Notice
import com.ruru.rubato.ui.PageHeader
import com.ruru.rubato.ui.UiText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val clockFormat get() = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

private fun formatTime(ms: Long): String = clockFormat.format(Date(ms))

/** S13 備份與還原（design S13）：左邊匯出，右邊從備份還原。從 S9 進來 */
@Composable
fun BackupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember { BackupManager(context) }
    var gameCount by remember { mutableStateOf<Int?>(null) }
    var lastExport by remember { mutableStateOf(manager.lastExportAt) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    var candidate by remember { mutableStateOf<RestoreCandidate?>(null) }

    LaunchedEffect(Unit) {
        gameCount = withContext(Dispatchers.IO) { GameRepository(RubatoDb.get(context)).count() }
    }

    fun runExport(uri: android.net.Uri?) {
        if (uri == null) return
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { manager.export(uri, System.currentTimeMillis()) }
                lastExport = manager.lastExportAt
                notice = Notice(UiText(R.string.s13_exported), problem = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = Notice(UiText(R.string.s13_export_failed), problem = true, detail = e.message)
            } finally {
                busy = false
            }
        }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME)) { uri -> runExport(uri) }
    val exporterBeforeRestore = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME)) { uri ->
        runExport(uri)
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            notice = null
            scope.launch {
                try {
                    candidate = withContext(Dispatchers.IO) { manager.inspect(uri) }
                } catch (e: BackupException) {
                    val id = when (e.problem) {
                        BackupProblem.NOT_BACKUP -> R.string.s13_err_not_backup
                        BackupProblem.TOO_NEW -> R.string.s13_err_too_new
                        BackupProblem.CORRUPT -> R.string.s13_err_corrupt
                    }
                    notice = Notice(UiText(id), problem = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    notice = Notice(UiText(R.string.s13_err_corrupt), problem = true)
                } finally {
                    busy = false
                }
            }
        }
    }

    // 結果提示浮在右下角，幾秒後自己消失（design〈共通版面〉），不佔版面、不蓋住左邊的「匯出」
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
            PageHeader(stringResource(R.string.s13_title), onBack)
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.s13_export_title), style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(8.dp))
                    val count = gameCount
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
                        lastExport?.let { stringResource(R.string.s13_last_export, formatTime(it)) } ?: stringResource(R.string.s13_never_exported),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { exporter.launch(defaultBackupName()) }, enabled = !busy) { Text(stringResource(R.string.s13_export_button)) }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.s13_restore_title), style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.s13_restore_body))
                    val count = gameCount
                    if (count != null && count > 0) Text(stringResource(R.string.s13_restore_replaces, count))
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        OutlinedButton(onClick = { opener.launch(arrayOf("*/*")) }, enabled = !busy) { Text(stringResource(R.string.s13_pick_backup)) }
                        if (busy) CircularProgressIndicator(Modifier.padding(start = 12.dp).height(24.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
        BottomNotice(notice, end = true) { shown -> if (notice === shown) notice = null }
    }

    candidate?.let { picked ->
        val current = gameCount ?: 0
        AlertDialog(
            onDismissRequest = {
                if (!busy) {
                    manager.discard(picked)
                    candidate = null
                }
            },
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
                TextButton(
                    onClick = {
                        manager.discard(picked)
                        candidate = null
                    },
                    enabled = !busy,
                ) { Text(stringResource(R.string.common_cancel)) }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { exporterBeforeRestore.launch(defaultBackupName()) }, enabled = !busy) {
                        Text(stringResource(R.string.s13_export_first))
                    }
                    TextButton(
                        onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { manager.restore(picked) }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    manager.discard(picked)
                                    candidate = null
                                    busy = false
                                    notice = Notice(UiText(R.string.s13_restore_failed), problem = true, detail = e.message)
                                }
                            }
                        },
                        enabled = !busy,
                    ) { Text(stringResource(R.string.s13_restore_button)) }
                }
            },
        )
    }
}

private const val BACKUP_MIME = "application/octet-stream"

/** 預設檔名 `Rubato-backup-YYYYMMDD.rubatobackup`（M-23） */
internal fun defaultBackupName(nowMs: Long = System.currentTimeMillis()): String =
    "Rubato-backup-" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(nowMs)) + ".rubatobackup"
