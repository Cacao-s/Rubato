package com.ruru.rubato.db

import com.ruru.rubato.core.Rank
import com.ruru.rubato.core.chart.ChartJson
import com.ruru.rubato.core.chart.ChartStats
import com.ruru.rubato.core.chart.PlaySpeed
import com.ruru.rubato.core.score.ScoreSummary
import com.ruru.rubato.edit.ChartSave
import com.ruru.rubato.edit.EditDraft
import com.ruru.rubato.prototype.DemoChart
import com.ruru.rubato.settings.AppLanguage
import com.ruru.rubato.settings.BackgroundSettings
import com.ruru.rubato.settings.GameSettings
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepositoryTest {
    private val driver = emptyDriver().also(RubatoSchema::create)
    private val db = RubatoDatabase(driver)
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
        best.record(id, PlaySpeed.NORMAL, summary(900_000), nowMs = 1)
        EditDraftStoreFor().save(EditDraft(id, 1, start, end, chart, 7))
        assertEquals("content://a", games.delete(id))
        assertTrue(games.list().isEmpty())
        assertNull(best.get(id, PlaySpeed.NORMAL))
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
        val first = best.record(id, PlaySpeed.NORMAL, summary(900_000, 50), nowMs = 1)!!
        assertEquals(BestOutcome.FIRST, first.outcome)
        val lower = best.record(id, PlaySpeed.NORMAL, summary(800_000, 80), nowMs = 1)!!
        assertEquals(BestOutcome.UNCHANGED, lower.outcome)
        assertEquals(900_000L, best.get(id, PlaySpeed.NORMAL)!!.score)
        assertEquals(80, best.get(id, PlaySpeed.NORMAL)!!.maxCombo)
        val higher = best.record(id, PlaySpeed.NORMAL, summary(950_000, 10), nowMs = 1)!!
        assertEquals(BestOutcome.NEW_RECORD, higher.outcome)
        assertEquals(900_000L, higher.previous!!.score)
        assertEquals(Rank.S, best.get(id, PlaySpeed.NORMAL)!!.rank)
        assertEquals(80, best.get(id, PlaySpeed.NORMAL)!!.maxCombo)
        assertFalse(games.list().single().chartChanged)
    }

    @Test
    fun chartChangedAfterSaveThenClearedByEqualScore() {
        val id = games.create(song("content://a"), start, end, chart, 1)
        best.record(id, PlaySpeed.NORMAL, summary(1_000_000), nowMs = 1)
        val notes = chart.playableNotes(start, end)
        DbChartStore(db, games).save(ChartSave(id, chart, start, end, 20, ChartStats.counts(notes), 1))
        assertTrue(games.list().single().chartChanged)
        val again = best.record(id, PlaySpeed.NORMAL, summary(1_000_000), nowMs = 1)!!
        assertEquals(BestOutcome.REFRESHED, again.outcome)
        assertFalse(games.list().single().chartChanged)
    }

    @Test
    fun everySpeedHasItsOwnBestRecord() {
        val id = games.create(song("content://a"), start, end, chart, 1)
        best.record(id, PlaySpeed.NORMAL, summary(900_000), nowMs = 1)
        assertEquals(BestOutcome.FIRST, best.record(id, PlaySpeed.DOUBLE, summary(700_000), nowMs = 2)!!.outcome)
        assertEquals(900_000L, best.get(id, PlaySpeed.NORMAL)!!.score)
        assertEquals(900_000L, games.list().single().best!!.score)
        games.setSpeed(id, PlaySpeed.DOUBLE)
        assertEquals(700_000L, games.list().single().best!!.score)
        games.setSpeed(id, PlaySpeed.FAST)
        assertNull(games.list().single().best)
        assertEquals(2, games.list().single().bests.size)
        assertTrue(best.exists(id))
    }

    @Test
    fun aGameWithoutASpeedOfItsOwnFollowsTheSettings() {
        val id = games.create(song("content://a"), start, end, chart, 1)
        assertFalse(best.exists(id))
        DbGameSettingsStore(db).save(GameSettings(speed = PlaySpeed.FAST))
        assertEquals(PlaySpeed.FAST, games.list().single().speed)
        assertNull(games.list().single().ownSpeed)
        games.setSpeed(id, PlaySpeed.NORMAL)
        assertEquals(PlaySpeed.NORMAL, games.list().single().speed)
        games.setSpeed(id, null)
        assertEquals(PlaySpeed.FAST, games.list().single().speed)
    }

    @Test
    fun everyFinishedGameIsKeptNewestFirst() {
        val a = games.create(song("content://a", "A"), start, end, chart, 1)
        val b = games.create(song("content://b", "B"), start, end, chart, 1)
        val records = PlayRecordRepository(db)
        val worse = ScoreSummary(500_000, Rank.C, 9, 4, 3, 2, 1)
        best.record(a, PlaySpeed.NORMAL, summary(900_000), nowMs = 10)
        best.record(b, PlaySpeed.DOUBLE, worse, nowMs = 30)
        best.record(a, PlaySpeed.NORMAL, worse, nowMs = 20)
        assertEquals(listOf(30L, 20L, 10L), records.list().map { it.playedAt })
        val latest = records.list().first()
        assertEquals(worse, latest.summary)
        assertEquals(PlaySpeed.DOUBLE, latest.speed)
        assertEquals("B", latest.title)
        games.delete(a)
        assertEquals(listOf(b), records.list().map { it.gameId })
    }

    @Test
    fun theBackgroundPictureIsReplacedAndDeleted() {
        val store = BackgroundStore(db)
        assertNull(store.load())
        store.save(byteArrayOf(1, 2))
        store.save(byteArrayOf(3))
        assertEquals(listOf<Byte>(3), store.load()!!.toList())
        val large = ByteArray(2_600_001) { (it * 31).toByte() }
        store.save(large)
        assertArrayEquals(large, store.load())
        store.delete()
        assertNull(store.load())
    }

    @Test
    fun aSongThatStartsLaterMovesEveryGameOfTheFileAndItsDraft() {
        val old = song("content://old", "Old")
        val a = games.create(old, start, end, chart, 1)
        val b = games.create(old, start, end, chart, 2)
        val other = games.create(song("content://other", "Other"), start, end, chart, 3)
        DbEditDraftStore(db).save(EditDraft(b, 1, start, end, chart, 7))
        games.reassignSong(a, song("content://new", "New"), offsetMs = 640)
        for (id in listOf(a, b)) {
            val row = games.row(id)!!
            assertEquals(start + 640, row.range_start_ms)
            assertEquals(chart.notes[0].t + 640, ChartJson.decode(row.chart_json).notes[0].t)
            assertEquals("moving is not an edit", 1L, row.chart_rev)
        }
        assertEquals(start, games.row(other)!!.range_start_ms)
        val draft = DbEditDraftStore(db).load(b)!!
        assertEquals(end + 640, draft.rangeEndMs)
        assertEquals(chart.notes[0].t + 640, draft.chart.notes[0].t)
    }

    @Test
    fun settingsDefaultsAndRoundTrip() {
        val store = DbGameSettingsStore(db)
        assertEquals(GameSettings(), store.load())
        val changed = GameSettings(
            AppLanguage.EN, "night", hitSound = false, hitSoundBluetooth = true, uiSound = false, speed = PlaySpeed.FAST,
            haptic = false, background = BackgroundSettings(on = true, dim = 10, blur = 90),
        )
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
