package com.ruru.rubato.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ruru.rubato.settings.AutoBackupFile
import com.ruru.rubato.settings.DeviceStore
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** S13: keeps one file the player picked, for example in Google Drive, up to date whenever the app is left. */
class AutoBackup(
    context: Context,
    private val manager: BackupManager,
    private val device: DeviceStore,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val keepAccess: (Uri) -> Boolean = { keep(context.applicationContext, it) },
) {
    enum class Status { OFF, SAVED, FAILED, LOST }

    enum class Choice { STARTED, NO_LASTING_ACCESS, HOLDS_A_BACKUP }

    private val context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lock = Mutex()

    var status: Status by mutableStateOf(device.autoBackup.let { if (it == null) Status.OFF else if (it.savedAt == null) Status.FAILED else Status.SAVED })
        private set
    var savedAt: Long? by mutableStateOf(device.autoBackup?.savedAt)
        private set
    var fileName: String? by mutableStateOf(null)
        private set

    suspend fun load() = lock.withLock {
        val file = device.autoBackup ?: return@withLock
        fileName = withContext(Dispatchers.IO) { nameOf(file.uri) }
        if (fileName == null) status = Status.LOST else if (status == Status.LOST) status = Status.SAVED
    }

    suspend fun choose(uri: Uri): Choice {
        val old = device.autoBackup
        if (old?.uri != uri) {
            if (withContext(Dispatchers.IO) { hasContent(uri) }) return Choice.HOLDS_A_BACKUP
            if (!keepAccess(uri)) return Choice.NO_LASTING_ACCESS
        }
        lock.withLock {
            device.autoBackup = AutoBackupFile(uri, null, null)
            old?.uri?.takeIf { it != uri }?.let(::release)
        }
        write()
        load()
        return Choice.STARTED
    }

    fun stop() {
        val old = device.autoBackup ?: return
        device.autoBackup = null
        release(old.uri)
        status = Status.OFF
        savedAt = null
        fileName = null
    }

    fun onAppLeft() {
        if (device.autoBackup != null) scope.launch { write() }
    }

    internal suspend fun write() = lock.withLock {
        val file = device.autoBackup ?: return@withLock
        val now = nowMs()
        status = withContext(Dispatchers.IO) {
            try {
                manager.exportIfChanged(file.uri, file.digest, now)?.let { digest ->
                    if (device.autoBackup?.uri == file.uri) device.autoBackup = AutoBackupFile(file.uri, now, digest)
                }
                Status.SAVED
            } catch (e: FileNotFoundException) {
                Status.LOST.also { Log.w(TAG, "the file is gone", e) }
            } catch (e: SecurityException) {
                Status.LOST.also { Log.w(TAG, "no access any more", e) }
            } catch (e: Exception) {
                Status.FAILED.also { Log.w(TAG, "not written", e) }
            }
        }
        if (device.autoBackup == null) status = Status.OFF
        savedAt = device.autoBackup?.savedAt
    }

    private fun nameOf(uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (e: Exception) {
        Log.w(TAG, "cannot ask for the name", e)
        null
    }

    private fun hasContent(uri: Uri): Boolean = try {
        context.contentResolver.openInputStream(uri)?.use { it.read() >= 0 } ?: false
    } catch (_: IOException) {
        false
    }

    private fun release(uri: Uri) = try {
        context.contentResolver.releasePersistableUriPermission(uri, ACCESS)
    } catch (_: SecurityException) {
    }

    companion object {
        private const val TAG = "AutoBackup"
        private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        fun suggestedName(model: String = Build.MODEL): String =
            "Rubato-" + model.map { if (it.isLetterOrDigit() || it in " ._-") it else '_' }.joinToString("").trim() + ".rubatobackup"

        private fun keep(context: Context, uri: Uri): Boolean = try {
            context.contentResolver.takePersistableUriPermission(uri, ACCESS)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
