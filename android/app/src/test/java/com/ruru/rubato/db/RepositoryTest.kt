package com.ruru.rubato.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.ruru.rubato.core.Rank
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.score.ScoreSummary
import com.ruru.rubato.edit.ChartSave
import com.ruru.rubato.edit.EditDraft
import com.ruru.rubato.prototype.DemoChart
import com.ruru.rubato.settings.AppLanguage
import com.ruru.rubato.settings.GameSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoryTest {
    private val db: RubatoDatabase = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).let {
        it.execute(null, "PRAGMA foreign_keys = ON", 0)
        RubatoDatabase.Schema.create(it)
        RubatoDatabase(it)
    }
    private val games = GameRepository(db)
    private val best = BestRecordRepository(db, games)
    private val chart = DemoChart.build()
    private val start = DemoChart.RANGE_START_MS
    private val end = DemoChart.RANGE_END_MS

    private fun song(uri: String, title: String? = "Song", duration: Long = 200_000) =
        SongRef(uri, SongKind.DOCUMENT, title, "Artist", "$title.mp3", duration)

    private fun summary(score: Long, combo: Int = 10) = ScoreSummary(score, Rank.of(score), combo, 1, 0, 0, 0)

    @Test
    fun createAndListWithDerivedFields() {
        val id = games.create(song("content://a"), start, end, chart, nowMs = 1000)
        val item = games.list().single()
        assertEquals(id, item.id)
        assertEquals("Song", item.title)
        assertEquals(1, item.chartRev)
        assertNull(item.best)
        assertNull(item.lastPlayedAt)
        val counts = ChartStats.counts(chart.playableNotes(start, end))
        assertEquals(counts.tap, item.tapCount)
        assertEquals(counts.hold, item.holdCount)
        assertEquals(counts.line, item.lineCount)
        assertNotNull(games.chart(id))
        assertEquals(1, games.dataVersion.value.toInt())
    }

    @Test
    fun demoSongIsStoredAsAssetSource() {
        val demo = SongRef(DemoSongRef.URI, SongKind.ASSET, "Demo", "Rubato", "demo-song.mp3", 90_000)
        games.create(demo, start, end, chart, nowMs = 1000)
        val song = games.list().single().song
        assertEquals("asset", song?.source)
        assertEquals(DemoSongRef.URI, song?.uri)
    }

    @Test
    fun markPlayedUpdatesLastPlayed() {
        val id = games.create(song("content://a"), start, end, chart, nowMs = 1000)
        games.markPlayed(id, 5000)
        assertEquals(5000L, games.list().single().lastPlayedAt)
    }

    @Test
    fun deleteCascadesBestAndDraft() {
        val id = games.create(song("content://a"), start, end, chart, nowMs = 1000)
        best.record(id, summary(900_000))
        EditDraftStoreFor().save(EditDraft(id, 1, start, end, chart, 7))
        assertEquals("content://a", games.delete(id))
        assertTrue(games.list().isEmpty())
        assertNull(best.get(id))
        assertNull(db.editDraftQueries.draftByGame(id).executeAsOneOrNull())
    }

    private fun EditDraftStoreFor() = DbEditDraftStore(db)

    @Test
    fun reassignChangesAllGamesOfSameFile() {
        val a = games.create(song("content://old", "Old"), start, end, chart, 1)
        val b = games.create(song("content://old", "Old"), start, end, chart, 2)
        val other = games.create(song("content://other", "Other"), start, end, chart, 3)
        val result = games.reassignSong(a, song("content://new", "New", 123_000))
        assertEquals(1, result.others)
        assertEquals("content://old", result.oldUri)
        val byId = games.list().associateBy { it.id }
        assertEquals("content://new", byId.getValue(a).song?.uri)
        assertEquals("content://new", byId.getValue(b).song?.uri)
        assertEquals("New", byId.getValue(b).title)
        assertEquals(123_000L, byId.getValue(b).song?.durationMs)
        assertEquals("content://other", byId.getValue(other).song?.uri)
        assertEquals(0, games.usageOf("content://old"))
    }

    @Test
    fun chartStoreSaveBumpsRevDeletesDraftInOneTransaction() {
        val id = games.create(song("content://a"), start, end, chart, 1)
        val store = DbChartStore(db, games)
        val drafts = DbEditDraftStore(db)
        drafts.save(EditDraft(id, 1, start, end, chart, 9))
        val notes = chart.playableNotes(start, end)
        val rev = store.save(
            ChartSave(id, chart, start + 1000, end, 33, ChartStats.counts(notes), ChartStats.maxSimultaneous(notes)),
        )
        assertEquals(2, rev)
        val loaded = store.load(id)!!
        assertEquals(2, loaded.chartRev)
        assertEquals(start + 1000, loaded.rangeStartMs)
        assertEquals(33, games.list().single().difficulty)
        assertNull(drafts.load(id))
    }

    @Test
    fun editDraftRoundTrip() {
        val id = games.create(song("content://a"), start, end, chart, 1)
        val drafts = DbEditDraftStore(db)
        assertNull(drafts.load(id))
        drafts.save(EditDraft(id, 1, start, end, chart, 11))
        drafts.save(EditDraft(id, 1, start, end - 1000, chart, 12))
        val loaded = drafts.load(id)!!
        assertEquals(end - 1000, loaded.rangeEndMs)
        assertEquals(12L, loaded.savedAtMs)
        assertEquals(chart.notes.size, loaded.chart.notes.size)
        drafts.delete(id)
        assertNull(drafts.load(id))
    }

    @Test
    fun bestRecordFollowsRules() {
        val id = games.create(song("content://a"), start, end, chart, 1)
        val first = best.record(id, summary(900_000, 50))!!
        assertEquals(BestOutcome.FIRST, first.outcome)
        val lower = best.record(id, summary(800_000, 80))!!
        assertEquals(BestOutcome.UNCHANGED, lower.outcome)
        assertEquals(900_000L, best.get(id)!!.score)
        assertEquals(80, best.get(id)!!.maxCombo)
        val higher = best.record(id, summary(950_000, 10))!!
        assertEquals(BestOutcome.NEW_RECORD, higher.outcome)
        assertEquals(900_000L, higher.previous!!.score)
        assertEquals(Rank.S, best.get(id)!!.rank)
        assertEquals(80, best.get(id)!!.maxCombo)
        assertFalse(games.list().single().chartChanged)
    }

    @Test
    fun chartChangedAfterSaveThenClearedByEqualScore() {
        val id = games.create(song("content://a"), start, end, chart, 1)
        best.record(id, summary(1_000_000))
        val notes = chart.playableNotes(start, end)
        DbChartStore(db, games).save(ChartSave(id, chart, start, end, 20, ChartStats.counts(notes), 1))
        assertTrue(games.list().single().chartChanged)
        val again = best.record(id, summary(1_000_000))!!
        assertEquals(BestOutcome.REFRESHED, again.outcome)
        assertFalse(games.list().single().chartChanged)
    }

    @Test
    fun settingsDefaultsAndRoundTrip() {
        val store = DbGameSettingsStore(db)
        assertEquals(GameSettings(), store.load())
        val changed = GameSettings(AppLanguage.EN, "night", hitSound = false, hitSoundBluetooth = true, uiSound = false)
        store.save(changed)
        assertEquals(changed, store.load())
    }

    @Test
    fun sortOrders() {
        val a = games.create(song("content://a", "b-song"), start, end, chart, 10)
        val b = games.create(song("content://b", "a-song"), start, end, chart, 20)
        games.markPlayed(a, 30)
        val list = games.list()
        assertEquals(listOf(a, b), list.sortedBy(ListSort.PLAYED).map { it.id })
        assertEquals(listOf(b, a), list.sortedBy(ListSort.CREATED).map { it.id })
        assertEquals(listOf(b, a), list.sortedBy(ListSort.TITLE).map { it.id })
    }
}
