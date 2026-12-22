package com.ruru.rubato.backup

import android.content.Context
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruru.rubato.db.GameRepository
import com.ruru.rubato.db.RubatoDb
import com.ruru.rubato.db.SongKind
import com.ruru.rubato.db.SongRef
import com.ruru.rubato.prototype.DemoChart
import com.ruru.rubato.settings.DeviceStore
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** S13：匯出的快照、還原前檢查、還原換檔（在真的 Android SQLite 上跑；重開 App 的那一步換成空動作） */
@RunWith(AndroidJUnit4::class)
class BackupManagerTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "backup-test")
    private var restarted = false
    private val manager by lazy { BackupManager(context) { restarted = true } }

    private fun games() = GameRepository(RubatoDb.get(context))

    private fun song(n: Int) = SongRef("content://media/external/audio/media/$n", SongKind.MEDIA_STORE, "Song $n", "Artist", "s$n.mp3", 200_000)

    private fun addGames(vararg numbers: Int) {
        val repo = games()
        for (n in numbers) repo.create(song(n), DemoChart.RANGE_START_MS, DemoChart.RANGE_END_MS, DemoChart.build(), System.currentTimeMillis())
    }

    @Before
    fun clean() {
        dir.deleteRecursively()
        dir.mkdirs()
        val repo = games()
        repo.list().forEach { repo.delete(it.id) }
        DeviceStore(context).lastExportAt = null
    }

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun exportTo(name: String): File {
        val file = File(dir, name)
        manager.export(Uri.fromFile(file), System.currentTimeMillis())
        return file
    }

    @Test
    fun exportThenInspectReportsGameCountAndExportTime() {
        addGames(1, 2)
        val before = System.currentTimeMillis()
        val file = exportTo("a.rubatobackup")
        assertTrue(file.length() > 0)
        assertNotNull(DeviceStore(context).lastExportAt)
        val candidate = manager.inspect(Uri.fromFile(file))
        assertEquals(2, candidate.gameCount)
        assertTrue(candidate.exportedAt!! >= before)
        assertEquals(setOf(song(1).uri, song(2).uri), candidate.songUris)
        manager.discard(candidate)
    }

    @Test
    fun exportWithNoGamesStillWorks() {
        val candidate = manager.inspect(Uri.fromFile(exportTo("empty.rubatobackup")))
        assertEquals(0, candidate.gameCount)
        manager.discard(candidate)
    }

    @Test
    fun restoreReplacesEverythingAndDoesNotTouchDeviceSettings() {
        addGames(1, 2)
        val file = exportTo("b.rubatobackup")
        val device = DeviceStore(context)
        val exportedAt = device.lastExportAt
        games().let { repo -> repo.list().forEach { repo.delete(it.id) } }
        addGames(3)
        assertEquals(1, games().count())
        val candidate = manager.inspect(Uri.fromFile(file))
        manager.restore(candidate)
        assertTrue(restarted)
        assertFalse(candidate.file.exists())
        val after = games().list()
        assertEquals(2, after.size)
        assertEquals(setOf(song(1).uri, song(2).uri), after.mapNotNull { it.song?.uri }.toSet())
        assertEquals(exportedAt, device.lastExportAt)
        assertEquals(2, RestoreNoticeProbe.take(context))
    }

    @Test
    fun notABackupAndCorruptAndTooNewLeaveDataUntouched() {
        addGames(1)
        val text = File(dir, "text.rubatobackup").apply { writeText("hello") }
        assertEquals(BackupProblem.NOT_BACKUP, assertThrows(BackupException::class.java) { manager.inspect(Uri.fromFile(text)) }.problem)

        val good = exportTo("good.rubatobackup")
        val truncated = File(dir, "truncated.rubatobackup").apply { writeBytes(good.readBytes().copyOf((good.length() / 2).toInt())) }
        assertEquals(BackupProblem.CORRUPT, assertThrows(BackupException::class.java) { manager.inspect(Uri.fromFile(truncated)) }.problem)

        val newer = File(dir, "newer.rubatobackup").also { good.copyTo(it) }
        android.database.sqlite.SQLiteDatabase.openDatabase(newer.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("PRAGMA user_version = 99")
        }
        assertEquals(BackupProblem.TOO_NEW, assertThrows(BackupException::class.java) { manager.inspect(Uri.fromFile(newer)) }.problem)

        val otherDb = File(dir, "other.db")
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(otherDb, null).use { it.execSQL("CREATE TABLE t (x INTEGER)") }
        assertEquals(BackupProblem.NOT_BACKUP, assertThrows(BackupException::class.java) { manager.inspect(Uri.fromFile(otherDb)) }.problem)

        assertEquals(1, games().count())
        assertNull(File(context.cacheDir, "backup/candidate.db").takeIf { it.exists() })
    }

    @Test
    fun snapshotKeepsUserVersion() {
        val file = exportTo("v.rubatobackup")
        android.database.sqlite.SQLiteDatabase.openDatabase(file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use {
            val version = it.rawQuery("PRAGMA user_version", null).use { c -> c.moveToFirst(); c.getInt(0) }
            assertEquals(com.ruru.rubato.db.RubatoDatabase.Schema.version.toInt(), version)
        }
    }
}

private object RestoreNoticeProbe {
    fun take(context: Context): Int? = RestoreNotice.take(context)
}
