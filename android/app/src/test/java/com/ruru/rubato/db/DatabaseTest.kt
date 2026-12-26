package com.ruru.rubato.db

import app.cash.sqldelight.db.SqlDriver
import com.ruru.rubato.backup.BackupCheck
import com.ruru.rubato.core.Rank
import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.settings.GameSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DatabaseTest {
    /** Version 1 is what 1.0 of iOS and 0.2 of Android wrote. */
    private fun firstVersion(): SqlDriver = emptyDriver().also { driver ->
        RubatoSchema.migrate(driver, 0, 1)
        driver.execute(
            null,
            """
            INSERT INTO game (id, song_duration_ms, range_start_ms, range_end_ms, chart_json, difficulty, tap_count,
              hold_count, line_count, max_simul, derived_version, created_at)
              VALUES ('g', 200000, 0, 90000, '{}', 42, 1, 0, 0, 1, 1, 5)
            """,
            0,
        )
        driver.execute(null, "INSERT INTO best_record VALUES ('g', 912345, 'a', 77, 3)", 0)
        driver.execute(null, "UPDATE settings SET hit_sound = 0, theme_id = 'theme_2'", 0)
    }

    private fun upgraded(): SqlDriver = firstVersion().also { RubatoSchema.migrate(it, 1, RubatoSchema.version) }

    @Test
    fun insertsAndReadsBackGame() {
        val db = newDatabase()
        val game = Game(
            id = "0b9f4a7e-4a8e-4c1e-9d1a-2f6c1b7a9e01",
            song_uri = "content://media/external/audio/media/42",
            song_source = "media_store",
            song_title = "Test Song",
            song_artist = null,
            song_file_name = "test.mp3",
            song_duration_ms = 215_000,
            range_start_ms = 30_000,
            range_end_ms = 120_000,
            chart_json = """{"v":1}""",
            chart_rev = 1,
            difficulty = 42,
            tap_count = 120,
            hold_count = 10,
            line_count = 3,
            max_simul = 2,
            derived_version = 1,
            created_at = 1_766_313_000_000,
            last_played_at = null,
            speed = null,
            song_print = null,
        )

        db.gameQueries.insertGame(game)

        assertEquals(game, db.gameQueries.gameById(game.id).executeAsOne())
        assertNull(db.gameQueries.gameById("missing").executeAsOneOrNull())
    }

    @Test
    fun hasOnlyTheTablesTheOtherPlatformKnows() {
        val driver = emptyDriver().also(RubatoSchema::create)
        val tables = driver.rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'", 1).map { it[0] }.toSet()
        assertEquals(BackupCheck.REQUIRED_TABLES + setOf("play_record", "background_image"), tables)
        assertEquals(2L, RubatoSchema.version)
        assertEquals(1, driver.rows("SELECT id FROM settings", 1).size)
        assertEquals(1, driver.rows("SELECT id FROM backup_meta", 1).size)
    }

    @Test
    fun aDatabaseOfTheFirstVersionKeepsItsRecordsAsNormalSpeed() {
        val db = RubatoDatabase(upgraded())
        val game = GameRepository(db).list().single()
        assertEquals(mapOf(PlaySpeed.NORMAL to BestRecord(912_345, Rank.A, 77, 3)), game.bests)
        assertEquals(PlaySpeed.NORMAL, game.speed)
        assertNull(game.ownSpeed)
        assertEquals(GameSettings(themeId = "theme_2", hitSound = false), DbGameSettingsStore(db).load())
        assertTrue(PlayRecordRepository(db).list().isEmpty())
    }

    @Test
    fun anUpgradedDatabaseHasTheTablesOfANewOne() {
        val old = upgraded()
        val new = emptyDriver().also(RubatoSchema::create)
        val everything = "SELECT type, name, tbl_name, sql FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' ORDER BY type, name"
        assertEquals(new.rows(everything, 4), old.rows(everything, 4))
        for ((table) in new.rows("SELECT name FROM sqlite_master WHERE type = 'table'", 1)) {
            assertEquals("$table", new.rows("PRAGMA table_xinfo($table)", 7), old.rows("PRAGMA table_xinfo($table)", 7))
        }
        assertEquals("ok", old.rows("PRAGMA integrity_check", 1).single().single())
        assertTrue(old.rows("PRAGMA foreign_key_check", 1).isEmpty())
    }
}
