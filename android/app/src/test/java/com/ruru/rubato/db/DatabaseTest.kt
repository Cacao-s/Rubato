package com.ruru.rubato.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DatabaseTest {
    private fun newDatabase(): RubatoDatabase {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        driver.execute(null, "PRAGMA foreign_keys = ON", 0)
        RubatoDatabase.Schema.create(driver)
        return RubatoDatabase(driver)
    }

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
        )

        db.gameQueries.insertGame(game)

        assertEquals(game, db.gameQueries.gameById(game.id).executeAsOne())
        assertNull(db.gameQueries.gameById("missing").executeAsOneOrNull())
    }
}
