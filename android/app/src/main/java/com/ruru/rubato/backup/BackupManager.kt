package com.ruru.rubato.backup

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatDelegate
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.ruru.rubato.db.RubatoDb
import com.ruru.rubato.db.RubatoSchema
import com.ruru.rubato.settings.AppLanguage
import com.ruru.rubato.settings.DeviceStore
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** 用 Android 的 SQLite 讀備份檔的副本，不碰 App 自己的資料庫 */
class AndroidBackupSource(private val context: Context, private val file: File) : BackupSource, AutoCloseable {
    private var opened: SQLiteDatabase? = null
    private val db: SQLiteDatabase
        get() = opened ?: SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).also { opened = it }

    override fun hasSqliteHeader(): Boolean = try {
        file.inputStream().use { input ->
            val head = ByteArray(HEADER.size)
            input.read(head) == HEADER.size && head.contentEquals(HEADER)
        }
    } catch (_: IOException) {
        false
    }

    override fun integrityOk(): Boolean = db.rawQuery("PRAGMA integrity_check", null).use { it.moveToFirst() && it.getString(0) == "ok" }

    override fun tableNames(): Set<String> = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { cursor ->
        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    override fun settingsRowCount(): Int = count("SELECT COUNT(*) FROM settings")

    override fun userVersion(): Int = count("PRAGMA user_version")

    override fun gameCount(): Int = count("SELECT COUNT(*) FROM game")

    override fun exportedAt(): Long? = db.rawQuery("SELECT exported_at FROM backup_meta WHERE id = 1", null).use {
        if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null
    }

    override fun upgrade() {
        close()
        AndroidSqliteDriver(RubatoSchema, context, file.absolutePath).use { it.strings("PRAGMA user_version") }
    }

    override fun valuesOk(): Boolean = AndroidSqliteDriver(RubatoSchema, context, name = null).use { schema ->
        schema.strings("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT IN ('android_metadata', 'sqlite_sequence')").all { table ->
            val columns = schema.strings("SELECT name || ' ' || type || ' ' || \"notnull\" FROM pragma_table_info('$table')")
            columns.none { column ->
                val (name, type, notNull) = column.split(' ')
                val fits = when (type) {
                    "INTEGER" -> "typeof($name) = 'integer' AND $name BETWEEN -$MAX_NUMBER AND $MAX_NUMBER"
                    "BLOB" -> "typeof($name) = 'blob'"
                    else -> "typeof($name) = 'text'"
                }
                val bad = "NOT ($fits)" + if (notNull == "1") "" else " AND $name IS NOT NULL"
                count("SELECT EXISTS (SELECT 1 FROM $table WHERE $bad)") != 0
            }
        }
    }

    private fun SqlDriver.strings(sql: String): List<String> = executeQuery(
        null,
        sql,
        { cursor -> QueryResult.Value(buildList { while (cursor.next().value) cursor.getString(0)?.let(::add) }) },
        0,
    ).value

    override fun levels(): Sequence<BackupLevel> = sequence {
        for ((table, duration) in listOf("game" to "song_duration_ms", "edit_draft" to "NULL")) {
            db.rawQuery("SELECT chart_json, range_start_ms, range_end_ms, $duration FROM $table", null).use { cursor ->
                while (cursor.moveToNext()) {
                    yield(BackupLevel(cursor.getString(0), cursor.getLong(1), cursor.getLong(2), if (cursor.isNull(3)) null else cursor.getLong(3)))
                }
            }
        }
    }

    /** 備份裡遊戲用到的歌的位置：還原後，沒人用的長期權限要釋放 */
    fun songUris(): Set<String> = db.rawQuery("SELECT DISTINCT song_uri FROM game WHERE song_uri IS NOT NULL", null).use { cursor ->
        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    /** 備份裡的語言（`settings.language`）：還原後套用 */
    fun language(): String? = db.rawQuery("SELECT language FROM settings WHERE id = 1", null).use { if (it.moveToFirst()) it.getString(0) else null }

    fun hasPlayersOwn(): Boolean = count("SELECT EXISTS (SELECT 1 FROM game WHERE song_source IS NOT 'asset' OR chart_rev > 1)") != 0

    private fun count(sql: String): Int = db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    override fun close() {
        opened?.close()
        opened = null
    }

    companion object {
        private const val MAX_NUMBER = 1L shl 53
        private val HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    }
}

/** 通過檢查、等玩家在確認框按「還原」的備份檔（在 `cacheDir` 的候選檔，D-15） */
class RestoreCandidate(
    val file: File,
    val gameCount: Int,
    val exportedAt: Long?,
    val songUris: Set<String>,
    val language: String?,
)

enum class BackupProblem { NOT_BACKUP, CORRUPT, TOO_NEW }

class BackupException(val problem: BackupProblem) : Exception(problem.name)

/**
 * S13 備份與還原（D-15、data-model〈備份與還原〉）：整個資料庫一份快照，系統儲存／開啟畫面選位置。
 * 全部會碰檔案，在背景執行緒呼叫。
 */
class BackupManager(context: Context, private val restart: () -> Unit = { restartApp(context.applicationContext) }) {
    private val context = context.applicationContext
    private val device = DeviceStore(this.context)
    private val workDir: File get() = File(context.cacheDir, "backup").apply { mkdirs() }

    val lastExportAt: Long? get() = device.lastExportAt

    /** 匯出：快照 → 寫入匯出時間和 App 版本 → 複製到玩家選的位置；成功才記上次匯出時間（M-22） */
    fun export(target: Uri, nowMs: Long) {
        withSnapshot("export.db") { write(it, target, nowMs) }
        device.lastExportAt = nowMs
    }

    /** Writes [target] unless the data is what [lastDigest] was made from. Returns the digest of what was written. */
    fun exportIfChanged(target: Uri, lastDigest: String?, nowMs: Long): String? = withSnapshot("auto.db") { snapshot ->
        val digest = digest(snapshot)
        if (digest == lastDigest || lastDigest != null && !hasPlayersOwn(snapshot)) return@withSnapshot null
        write(snapshot, target, nowMs)
        digest
    }

    private fun <T> withSnapshot(name: String, use: (File) -> T): T {
        val snapshot = File(workDir, name)
        snapshot.delete()
        try {
            synchronized(replacing) { RubatoDb.snapshot(context, snapshot) }
            return use(snapshot)
        } finally {
            SQLiteDatabase.deleteDatabase(snapshot)
        }
    }

    private fun write(snapshot: File, target: Uri, nowMs: Long) {
        SQLiteDatabase.openDatabase(snapshot.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL(
                "UPDATE backup_meta SET exported_at = ?, exported_app_version = ? WHERE id = 1",
                arrayOf<Any>(nowMs, appVersion()),
            )
        }
        val stream = context.contentResolver.openOutputStream(target, "wt") ?: throw IOException("cannot open $target")
        stream.use { out -> snapshot.inputStream().use { it.copyTo(out) } }
    }

    private fun digest(file: File): String {
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                sha.update(buffer, 0, count)
            }
        }
        return sha.digest().joinToString("") { "%02x".format(it) }
    }

    private fun hasPlayersOwn(snapshot: File): Boolean = AndroidBackupSource(context, snapshot).use { it.hasPlayersOwn() }

    /** 選好備份檔：複製到候選檔再檢查。不是備份、壞了、太新都丟 [BackupException]，資料不動 */
    fun inspect(source: Uri): RestoreCandidate {
        val candidate = File(workDir, "candidate.db")
        SQLiteDatabase.deleteDatabase(candidate)
        try {
            val input = context.contentResolver.openInputStream(source) ?: throw IOException("cannot open $source")
            input.use { stream -> candidate.outputStream().use { stream.copyTo(it) } }
        } catch (e: IOException) {
            candidate.delete()
            throw BackupException(BackupProblem.CORRUPT)
        }
        AndroidBackupSource(context, candidate).use { reader ->
            return when (val verdict = BackupCheck.check(reader, RubatoSchema.version.toInt())) {
                is BackupVerdict.Ok -> RestoreCandidate(candidate, verdict.gameCount, verdict.exportedAt, reader.songUris(), reader.language())
                BackupVerdict.NotBackup -> discard(candidate, BackupProblem.NOT_BACKUP)
                BackupVerdict.Corrupt -> discard(candidate, BackupProblem.CORRUPT)
                BackupVerdict.TooNew -> discard(candidate, BackupProblem.TOO_NEW)
            }
        }
    }

    private fun discard(candidate: File, problem: BackupProblem): Nothing {
        SQLiteDatabase.deleteDatabase(candidate)
        throw BackupException(problem)
    }

    fun discard(candidate: RestoreCandidate) {
        SQLiteDatabase.deleteDatabase(candidate.file)
    }

    /**
     * 還原：關資料庫、刪 `-wal`、`-shm`，候選檔換上，釋放沒人用的長期權限，記下還原完成的提示，然後在同一個程序內重開 Activity
     * （舊版 schema 在 [inspect] 就升級好了；語言在重開後套用，見 [RestoreNotice]）。
     */
    fun restore(candidate: RestoreCandidate) {
        val db = RubatoDb.file(context)
        val staged = File(db.path + ".restoring")
        candidate.file.copyTo(staged, overwrite = true)
        synchronized(replacing) {
            RubatoDb.close()
            for (suffix in listOf("-wal", "-shm", "-journal")) File(db.path + suffix).delete()
            java.nio.file.Files.move(
                staged.toPath(),
                db.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            )
        }
        discard(candidate)
        val resolver = context.contentResolver
        val keep = candidate.songUris + setOfNotNull(device.autoBackup?.uri?.toString())
        for (permission in resolver.persistedUriPermissions) {
            if (permission.uri.toString() !in keep) {
                try {
                    resolver.releasePersistableUriPermission(permission.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {
                }
            }
        }
        RestoreNotice.save(context, candidate.gameCount)
        restart()
    }

    private fun appVersion(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    } catch (_: Exception) {
        ""
    }

    private companion object {
        val replacing = Any()
    }
}

/**
 * 還原完成的提示：還原會重開 App，所以把「還原了幾個遊戲」記在一個暫存的偏好設定檔，新的程序第一次開 S1 時顯示、套用備份裡的語言，然後清掉。
 * 這個檔不在 `rubato_device`，因為它不是 data-model 列的偏好設定，只是跨過重開的一次性旗標。
 */
object RestoreNotice {
    private const val FILE = "rubato_restore_notice"
    private const val KEY = "restored_games"

    fun save(context: Context, gameCount: Int) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt(KEY, gameCount).commit()
    }

    /** 回傳還原了幾個遊戲；沒有待顯示的提示是 null。拿過就清掉 */
    fun take(context: Context): Int? {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY)) return null
        val count = prefs.getInt(KEY, 0)
        prefs.edit().remove(KEY).commit()
        return count
    }

    /** 備份裡的語言和目前 App 套用的不同，就改成備份的（design〈備份與還原〉：套用備份裡的語言和主題） */
    fun applyLanguage(language: AppLanguage) {
        if (AppLanguage.fromLocales(AppCompatDelegate.getApplicationLocales()) != language) {
            AppCompatDelegate.setApplicationLocales(language.toLocales())
        }
    }
}

/**
 * 還原完成後重開 App：程序不結束（結束程序在 Pixel 4 上會連新開的 Activity 一起被收掉，回到桌面）。
 * 資料庫檔已換、舊的連線已關；用 CLEAR_TASK 開新的 Activity，舊的 Activity 和它的 ViewModel 隨之銷毀，
 * 新的 ViewModel 重新向 [RubatoDb] 開資料庫、重建所有 Repository，S1 再顯示「還原完成」。
 */
private fun restartApp(context: Context) {
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK) ?: return
    Handler(Looper.getMainLooper()).post { context.startActivity(launch) }
}
