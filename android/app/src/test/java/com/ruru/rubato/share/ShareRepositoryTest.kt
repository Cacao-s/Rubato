package com.ruru.rubato.share

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ruru.rubato.db.GameRepository
import com.ruru.rubato.db.RubatoDatabase
import com.ruru.rubato.db.SongKind
import com.ruru.rubato.db.SongLabel
import com.ruru.rubato.db.SongRef
import com.ruru.rubato.prototype.DemoChart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 匯入的遊戲（S12）：沒選歌也要留得住歌名、歌手、長度（UQ-05、M-25） */
class ShareRepositoryTest {
    private val db: RubatoDatabase = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).let {
        it.execute(null, "PRAGMA foreign_keys = ON", 0)
        RubatoDatabase.Schema.create(it)
        RubatoDatabase(it)
    }
    private val games = GameRepository(db)
    private val chart = DemoChart.build()
    private val start = DemoChart.RANGE_START_MS
    private val end = DemoChart.RANGE_END_MS
    private val friend = SongLabel("Song A", "Artist A", null, 252_000)

    @Test
    fun importedWithoutSongKeepsFriendsLabel() {
        val id = games.create(null, start, end, chart, nowMs = 1000, label = friend)
        val item = games.list().single { it.id == id }
        assertNull(item.song)
        assertEquals("Song A", item.title)
        assertEquals("Artist A", item.artist)
        assertEquals(friend, item.label)
        assertEquals(1, item.chartRev)
        assertNull(item.best)
    }

    @Test
    fun importedWithSongUsesMyPhonesTagsNotTheFriends() {
        val mine = SongRef("content://media/external/audio/media/7", SongKind.MEDIA_STORE, null, null, "mine.mp3", 251_000)
        val id = games.create(mine, start, end, chart, nowMs = 1000, label = friend)
        val row = games.row(id)!!
        assertEquals("content://media/external/audio/media/7", row.song_uri)
        assertEquals("media_store", row.song_source)
        assertNull(row.song_title)
        assertEquals("mine.mp3", row.song_file_name)
        assertEquals(251_000L, row.song_duration_ms)
    }

    @Test
    fun reassigningAnImportedGameFillsInTheSong() {
        val id = games.create(null, start, end, chart, nowMs = 1000, label = friend)
        val mine = SongRef("content://x", SongKind.DOCUMENT, "Song A", "Artist A", "a.mp3", 252_500)
        val result = games.reassignSong(id, mine)
        assertEquals(0, result.others)
        assertNull(result.oldUri)
        assertEquals("content://x", games.list().single().song?.uri)
    }

    @Test
    fun rowHasTheWholeChartForExport() {
        val id = games.create(null, start, end, chart, nowMs = 1000, label = friend)
        assertNotNull(games.row(id)?.chart_json)
        assertNull(games.row("missing"))
    }
}
