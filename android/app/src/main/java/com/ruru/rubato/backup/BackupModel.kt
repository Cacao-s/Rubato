package com.ruru.rubato.backup

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ruru.rubato.R
import com.ruru.rubato.db.GameRepository
import com.ruru.rubato.library.Notice
import com.ruru.rubato.settings.DeviceStore
import com.ruru.rubato.ui.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** S13 的狀態，活得比 Activity 久 */
class BackupModel(
    context: Context,
    private val scope: CoroutineScope,
    private val games: GameRepository,
    private val manager: BackupManager = BackupManager(context),
    val auto: AutoBackup = AutoBackup(context, manager, DeviceStore(context)),
) {
    var gameCount: Int? by mutableStateOf(null)
        private set
    var lastExport: Long? by mutableStateOf(manager.lastExportAt)
        private set
    var busy: Boolean by mutableStateOf(false)
        private set
    var notice: Notice? by mutableStateOf(null)
        private set

    /** 選好、檢查通過，等玩家確認的備份 */
    var candidate: RestoreCandidate? by mutableStateOf(null)
        private set

    /** 從 S9 進 S13 時呼叫 */
    fun open() {
        notice = null
    }

    suspend fun load() {
        gameCount = withContext(Dispatchers.IO) { games.count() }
        auto.load()
    }

    fun chooseAutoBackup(target: Uri?) {
        if (target == null) return
        notice = null
        background(onError = { Notice(UiText(R.string.s13_auto_failed), problem = true, detail = it.message) }) {
            when (auto.choose(target)) {
                AutoBackup.Choice.STARTED -> Unit
                AutoBackup.Choice.NO_LASTING_ACCESS -> notice = Notice(UiText(R.string.s13_auto_no_access), problem = true)
                AutoBackup.Choice.HOLDS_A_BACKUP -> notice = Notice(UiText(R.string.s13_auto_taken), problem = true)
            }
        }
    }

    fun dismissNotice(shown: Notice) {
        if (notice === shown) notice = null
    }

    fun export(target: Uri?) {
        if (target == null) return
        background(onError = { Notice(UiText(R.string.s13_export_failed), problem = true, detail = it.message) }) {
            withContext(Dispatchers.IO) { manager.export(target, System.currentTimeMillis()) }
            lastExport = manager.lastExportAt
            notice = Notice(UiText(R.string.s13_exported), problem = false)
        }
    }

    fun pick(source: Uri?) {
        if (source == null) return
        notice = null
        background(
            onError = {
                val id = when ((it as? BackupException)?.problem) {
                    BackupProblem.NOT_BACKUP -> R.string.s13_err_not_backup
                    BackupProblem.TOO_NEW -> R.string.s13_err_too_new
                    BackupProblem.CORRUPT, null -> R.string.s13_err_corrupt
                }
                Notice(UiText(id), problem = true)
            },
        ) { candidate = withContext(Dispatchers.IO) { manager.inspect(source) } }
    }

    fun cancelRestore() {
        if (busy) return
        candidate?.let(manager::discard)
        candidate = null
    }

    /** 成功的話 App 會重開 */
    fun restore() {
        val picked = candidate ?: return
        background(
            onError = {
                manager.discard(picked)
                candidate = null
                Notice(UiText(R.string.s13_restore_failed), problem = true, detail = it.message)
            },
        ) {
            withContext(Dispatchers.IO) { manager.restore(picked) }
            candidate = null
        }
    }

    private fun background(onError: (Exception) -> Notice, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = onError(e)
            } finally {
                busy = false
            }
        }
    }
}
