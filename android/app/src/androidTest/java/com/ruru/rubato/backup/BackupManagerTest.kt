package com.ruru.rubato.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlSchema
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.ruru.rubato.core.Rank
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.db.BestRecord
import com.ruru.rubato.db.DbEditDraftStore
import com.ruru.rubato.db.DbGameSettingsStore
import com.ruru.rubato.db.DemoSongRef
import com.ruru.rubato.db.GameRepository
import com.ruru.rubato.db.RubatoDb
import com.ruru.rubato.db.RubatoSchema
import com.ruru.rubato.db.SongKind
import com.ruru.rubato.db.SongRef
import com.ruru.rubato.demo.DemoSong
import com.ruru.rubato.edit.EditDraft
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
        SQLiteDatabase.openDatabase(newer.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("PRAGMA user_version = 99")
        }
        assertEquals(BackupProblem.TOO_NEW, assertThrows(BackupException::class.java) { manager.inspect(Uri.fromFile(newer)) }.problem)

        val otherDb = File(dir, "other.db")
        SQLiteDatabase.openOrCreateDatabase(otherDb, null).use { it.execSQL("CREATE TABLE t (x INTEGER)") }
        assertEquals(BackupProblem.NOT_BACKUP, assertThrows(BackupException::class.java) { manager.inspect(Uri.fromFile(otherDb)) }.problem)

        assertEquals(1, games().count())
        assertNull(File(context.cacheDir, "backup/candidate.db").takeIf { it.exists() })
    }

    private fun problem(file: File): BackupProblem? = try {
        manager.discard(manager.inspect(Uri.fromFile(file)))
        null
    } catch (e: BackupException) {
        e.problem
    }

    private fun edit(file: File, vararg sql: String) {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("PRAGMA ignore_check_constraints = ON")
            sql.forEach(db::execSQL)
        }
    }

    @Test
    fun aBackupWithImpossibleValuesIsRefused() {
        addGames(1)
        val good = exportTo("good.rubatobackup")
        assertNull(problem(good))
        val changes = listOf(
            "UPDATE game SET song_duration_ms = 9223372036854775807",
            "UPDATE game SET range_end_ms = 9223372036854775807",
            "UPDATE game SET range_start_ms = 9223372036854775000, range_end_ms = 9223372036854775807",
            "UPDATE game SET range_end_ms = 'later'",
            "UPDATE game SET created_at = -9223372036854775808",
            "UPDATE game SET last_played_at = 1e300",
            "UPDATE game SET chart_rev = 9223372036854775807",
            "UPDATE game SET song_title = x'ff'",
            "UPDATE settings SET hit_sound = 'yes'",
            "UPDATE backup_meta SET exported_at = 'today'",
            "UPDATE settings SET speed = 'fast'",
            "INSERT INTO background_image VALUES (1, 'not a picture')",
            "DROP TABLE play_record",
        ) + listOf("ALTER TABLE game DROP COLUMN difficulty").filter { Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE }
        for (change in changes) {
            val bad = File(dir, "bad.rubatobackup").also { good.copyTo(it, overwrite = true) }
            edit(bad, change)
            assertEquals(change, BackupProblem.CORRUPT, problem(bad))
        }
        assertEquals(1, games().count())
    }

    @Test
    fun theDemoLevelAndItsDraftAreAccepted() {
        val chart = DemoSong.loadChart(context)
        val demo = SongRef(DemoSongRef.URI, SongKind.ASSET, DemoSong.TITLE, DemoSong.ARTIST, "demo-song.mp3", DemoSong.DURATION_MS)
        val id = games().create(demo, DemoSong.RANGE_START_MS, DemoSong.RANGE_END_MS, chart, 1)
        DbEditDraftStore(RubatoDb.get(context)).save(EditDraft(id, 1, 10_000, 60_000, chart, 2))
        assertNull(problem(exportTo("demo.rubatobackup")))
    }

    @Test
    fun aBackupOfTheFirstVersionIsUpgradedBeforeItIsRestored() {
        val file = File(dir, "first.rubatobackup")
        AndroidSqliteDriver(
            object : SqlSchema<QueryResult.Value<Unit>> by RubatoSchema {
                override val version = 1L
                override fun create(driver: SqlDriver) = RubatoSchema.migrate(driver, 0, 1)
            },
            context,
            file.absolutePath,
        ).use { driver ->
            driver.execute(
                null,
                """
                INSERT INTO game (id, song_duration_ms, range_start_ms, range_end_ms, chart_json, difficulty, tap_count,
                  hold_count, line_count, max_simul, derived_version, created_at)
                  VALUES ('g', 200000, ?, ?, ?, 42, 1, 0, 0, 1, 1, 5)
                """,
                3,
            ) {
                bindLong(0, DemoChart.RANGE_START_MS)
                bindLong(1, DemoChart.RANGE_END_MS)
                bindString(2, ChartJson.encode(DemoChart.build()))
            }
            driver.execute(null, "INSERT INTO best_record VALUES ('g', 912345, 'a', 77, 3)", 0)
            driver.execute(null, "UPDATE settings SET theme_id = 'theme_2'", 0)
        }
        addGames(1)
        manager.restore(manager.inspect(Uri.fromFile(file)))
        val restored = games().list().single()
        assertEquals(BestRecord(912_345, Rank.A, 77, 3), restored.best)
        assertEquals("theme_2", DbGameSettingsStore(RubatoDb.get(context)).load().themeId)
        assertEquals("the picked file stays as it was", 1, userVersion(file))
        assertNull(problem(exportTo("again.rubatobackup")))

        edit(file, "UPDATE best_record SET score = 'high'")
        assertEquals(BackupProblem.CORRUPT, problem(file))
    }

    private fun userVersion(file: File): Int =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }

    @Test
    fun snapshotKeepsUserVersion() {
        assertEquals(RubatoSchema.version.toInt(), userVersion(exportTo("v.rubatobackup")))
    }
}

private object RestoreNoticeProbe {
    fun take(context: Context): Int? = RestoreNotice.take(context)
}
