import Foundation
import GRDB
import RubatoCore
import RubatoEditing
import Testing

@testable import RubatoKit

struct DatabaseTests {
    private let game = GameRow(
        id: "0b9f4a7e-4a8e-4c1e-9d1a-2f6c1b7a9e01", songUri: "content://media/external/audio/media/42",
        songSource: "media_store", songTitle: "Test Song", songArtist: nil, songFileName: "test.mp3",
        songDurationMs: 215_000, rangeStartMs: 30_000, rangeEndMs: 120_000, chartJson: #"{"v":1}"#, chartRev: 1,
        difficulty: 42, tapCount: 120, holdCount: 10, lineCount: 3, maxSimul: 2, derivedVersion: 1,
        createdAt: 1_766_313_000_000, lastPlayedAt: nil)

    @Test func insertsAndReadsBackGame() throws {
        let games = GameRepository(try RubatoDb(url: nil))
        try games.insert(game)
        #expect(try games.row(game.id) == game)
        #expect(try games.row("missing") == nil)
    }

    @Test func fileHasOnlyTheTablesAndroidKnows() throws {
        let folder = try TemporaryFolder()
        let url = folder.url.appendingPathComponent("rubato.db")
        let db = try RubatoDb(url: url)
        try GameRepository(db).insert(game)
        let tables = try db.read { try String.fetchSet($0, sql: "SELECT name FROM sqlite_master WHERE type = 'table'") }
        #expect(tables == BackupCheck.requiredTables)
        #expect(try db.read { try Int.fetchOne($0, sql: "PRAGMA user_version") } == 1)
        #expect(try FileManager.default.contentsOfDirectory(atPath: folder.url.path) == ["rubato.db"])
    }

    @Test func reopeningKeepsTheData() throws {
        let folder = try TemporaryFolder()
        let url = folder.url.appendingPathComponent("rubato.db")
        try GameRepository(RubatoDb(url: url)).insert(game)
        #expect(try GameRepository(RubatoDb(url: url)).count() == 1)
    }

    @Test func damagedFileIsSetAsideInsteadOfBlockingTheApp() throws {
        let folder = try TemporaryFolder()
        let url = try folder.file("rubato.db", String(repeating: "not a database ", count: 200))
        let db = try RubatoDb.openOrReset(url, nowMs: 7)
        #expect(try GameRepository(db).count() == 0)
        #expect(FileManager.default.fileExists(atPath: url.path + ".damaged-7"))
    }
}

struct RepositoryTests {
    private let db: RubatoDb
    private let games: GameRepository
    private let best: BestRecordRepository
    private let chart = DemoChart.build()
    private let start = DemoChart.rangeStartMs
    private let end = DemoChart.rangeEndMs

    init() throws {
        db = try RubatoDb(url: nil)
        games = GameRepository(db)
        best = BestRecordRepository(db, games)
    }

    private func song(_ uri: String, _ title: String = "Song", _ duration: Int64 = 200_000) -> SongRef {
        SongRef(
            uri: uri, source: SongKind.document, title: title, artist: "Artist", fileName: "\(title).mp3",
            durationMs: duration)
    }

    private func create(_ song: SongRef, _ nowMs: Int64 = 1) throws -> String {
        try games.create(song, rangeStartMs: start, rangeEndMs: end, chart: chart, nowMs: nowMs)
    }

    private func summary(_ score: Int64, _ combo: Int = 10) -> ScoreSummary {
        ScoreSummary(score: score, rank: Rank.of(score), maxCombo: combo, perfect: 1, great: 0, good: 0, miss: 0)
    }

    private func draft(_ id: String, end: Int64, savedAt: Int64) -> EditDraft {
        EditDraft(gameId: id, baseChartRev: 1, rangeStartMs: start, rangeEndMs: end, chart: chart, savedAtMs: savedAt)
    }

    @Test func createAndListWithDerivedFields() throws {
        let id = try create(song("content://a"), 1000)
        let item = try #require(try games.list().first)
        #expect(item.id == id)
        #expect(item.title == "Song")
        #expect(item.chartRev == 1)
        #expect(item.best == nil)
        #expect(item.lastPlayedAt == nil)
        let counts = ChartStats.counts(chart.playableNotes(rangeStartMs: start, rangeEndMs: end))
        #expect(item.tapCount == counts.tap)
        #expect(item.holdCount == counts.hold)
        #expect(item.lineCount == counts.line)
        #expect(try games.chart(id) != nil)
        #expect(games.dataVersion == 1)
    }

    @Test func demoSongIsStoredAsAssetSource() throws {
        _ = try create(
            SongRef(
                uri: DemoSongRef.uri, source: SongKind.asset, title: "Demo", artist: "Rubato",
                fileName: "demo-song.mp3", durationMs: 90_000))
        let song = try #require(try games.list().first?.song)
        #expect(song.source == "asset")
        #expect(song.uri == "asset:demo/demo-song.mp3")
    }

    @Test func markPlayedUpdatesLastPlayed() throws {
        let id = try create(song("content://a"))
        try games.markPlayed(id, nowMs: 5000)
        #expect(try games.list().first?.lastPlayedAt == 5000)
    }

    @Test func deleteCascadesBestAndDraft() throws {
        let id = try create(song("content://a"))
        try best.record(id, summary(900_000))
        try DbEditDraftStore(db).save(draft(id, end: end, savedAt: 7))
        #expect(try games.delete(id) == "content://a")
        #expect(try games.list().isEmpty)
        #expect(try best.get(id) == nil)
        #expect(try db.read { try Int.fetchOne($0, sql: "SELECT COUNT(*) FROM edit_draft") } == 0)
    }

    @Test func reassignChangesAllGamesOfSameFile() throws {
        let a = try create(song("content://old", "Old"), 1)
        let b = try create(song("content://old", "Old"), 2)
        let other = try create(song("content://other", "Other"), 3)
        let result = try games.reassignSong(a, song("content://new", "New", 123_000))
        #expect(result == Reassigned(others: 1, oldUri: "content://old"))
        let byId = Dictionary(uniqueKeysWithValues: try games.list().map { ($0.id, $0) })
        #expect(byId[a]?.song?.uri == "content://new")
        #expect(byId[b]?.song?.uri == "content://new")
        #expect(byId[b]?.title == "New")
        #expect(byId[b]?.song?.durationMs == 123_000)
        #expect(byId[other]?.song?.uri == "content://other")
        #expect(try games.usageOf("content://old") == 0)
    }

    @Test func chartStoreSaveBumpsRevDeletesDraftInOneTransaction() throws {
        let id = try create(song("content://a"))
        let store = DbChartStore(db, games)
        let drafts = DbEditDraftStore(db)
        try drafts.save(draft(id, end: end, savedAt: 9))
        let notes = chart.playableNotes(rangeStartMs: start, rangeEndMs: end)
        let rev = try store.save(
            ChartSave(
                gameId: id, chart: chart, rangeStartMs: start + 1000, rangeEndMs: end, difficulty: 33,
                counts: ChartStats.counts(notes), maxSimultaneous: ChartStats.maxSimultaneous(notes)))
        #expect(rev == 2)
        let loaded = try #require(try store.load(id))
        #expect(loaded.chartRev == 2)
        #expect(loaded.rangeStartMs == start + 1000)
        #expect(try games.list().first?.difficulty == 33)
        #expect(try drafts.load(id) == nil)
    }

    @Test func savingADeletedGameChangesNothing() throws {
        let store = DbChartStore(db, games)
        #expect(throws: GameMissingError.self) {
            try store.save(
                ChartSave(
                    gameId: "gone", chart: chart, rangeStartMs: start, rangeEndMs: end, difficulty: 1,
                    counts: NoteCounts(tap: 1, hold: 0, line: 0), maxSimultaneous: 1))
        }
        #expect(games.dataVersion == 0)
    }

    @Test func editDraftRoundTrip() throws {
        let id = try create(song("content://a"))
        let drafts = DbEditDraftStore(db)
        #expect(try drafts.load(id) == nil)
        try drafts.save(draft(id, end: end, savedAt: 11))
        try drafts.save(draft(id, end: end - 1000, savedAt: 12))
        let loaded = try #require(try drafts.load(id))
        #expect(loaded.rangeEndMs == end - 1000)
        #expect(loaded.savedAtMs == 12)
        #expect(loaded.chart.notes.count == chart.notes.count)
        try drafts.delete(id)
        #expect(try drafts.load(id) == nil)
    }

    @Test func unreadableDraftIsDropped() throws {
        let id = try create(song("content://a"))
        let drafts = DbEditDraftStore(db)
        try drafts.save(draft(id, end: end, savedAt: 11))
        try db.write { try $0.execute(sql: "UPDATE edit_draft SET chart_json = '{broken'") }
        #expect(try drafts.load(id) == nil)
        #expect(try db.read { try Int.fetchOne($0, sql: "SELECT COUNT(*) FROM edit_draft") } == 0)
    }

    @Test func bestRecordFollowsRules() throws {
        let id = try create(song("content://a"))
        #expect(try best.record(id, summary(900_000, 50))?.outcome == .first)
        #expect(try best.record(id, summary(800_000, 80))?.outcome == .unchanged)
        #expect(try best.get(id)?.score == 900_000)
        #expect(try best.get(id)?.maxCombo == 80)
        let higher = try #require(try best.record(id, summary(950_000, 10)))
        #expect(higher.outcome == .newRecord)
        #expect(higher.previous?.score == 900_000)
        #expect(try best.get(id)?.rank == .s)
        #expect(try best.get(id)?.maxCombo == 80)
        #expect(try games.list().first?.chartChanged == false)
    }

    @Test func chartChangedAfterSaveThenClearedByEqualScore() throws {
        let id = try create(song("content://a"))
        try best.record(id, summary(1_000_000))
        let notes = chart.playableNotes(rangeStartMs: start, rangeEndMs: end)
        _ = try DbChartStore(db, games).save(
            ChartSave(
                gameId: id, chart: chart, rangeStartMs: start, rangeEndMs: end, difficulty: 20,
                counts: ChartStats.counts(notes), maxSimultaneous: 1))
        #expect(try games.list().first?.chartChanged == true)
        #expect(try best.record(id, summary(1_000_000))?.outcome == .refreshed)
        #expect(try games.list().first?.chartChanged == false)
    }

    @Test func settingsDefaultsAndRoundTrip() throws {
        let store = DbGameSettingsStore(db)
        #expect(store.load() == GameSettings())
        let changed = GameSettings(
            language: .en, themeId: "night", hitSound: false, hitSoundBluetooth: true, uiSound: false)
        try store.save(changed)
        #expect(store.load() == changed)
    }

    @Test func sortOrders() throws {
        let a = try create(song("content://a", "b-song"), 10)
        let b = try create(song("content://b", "a-song"), 20)
        try games.markPlayed(a, nowMs: 30)
        let list = try games.list()
        #expect(list.sorted(by: .played).map(\.id) == [a, b])
        #expect(list.sorted(by: .created).map(\.id) == [b, a])
        #expect(list.sorted(by: .title).map(\.id) == [b, a])
    }
}

/// Imported games keep the friend's names until a song is chosen.
struct ShareRepositoryTests {
    private let games: GameRepository
    private let chart = DemoChart.build()
    private let friend = SongLabel(title: "Song A", artist: "Artist A", fileName: nil, durationMs: 252_000)

    init() throws { games = GameRepository(try RubatoDb(url: nil)) }

    private func create(_ song: SongRef?) throws -> String {
        try games.create(
            song, rangeStartMs: DemoChart.rangeStartMs, rangeEndMs: DemoChart.rangeEndMs, chart: chart, nowMs: 1000,
            label: friend)
    }

    @Test func importedWithoutSongKeepsFriendsLabel() throws {
        let id = try create(nil)
        let item = try #require(try games.list().first { $0.id == id })
        #expect(item.song == nil)
        #expect(item.title == "Song A")
        #expect(item.artist == "Artist A")
        #expect(item.label == friend)
        #expect(item.chartRev == 1)
        #expect(item.best == nil)
    }

    @Test func importedWithSongUsesMyPhonesTagsNotTheFriends() throws {
        let uri = "content://media/external/audio/media/7"
        let id = try create(
            SongRef(
                uri: uri, source: SongKind.mediaStore, title: nil, artist: nil, fileName: "mine.mp3",
                durationMs: 251_000))
        let row = try #require(try games.row(id))
        #expect(row.songUri == uri)
        #expect(row.songSource == "media_store")
        #expect(row.songTitle == nil)
        #expect(row.songFileName == "mine.mp3")
        #expect(row.songDurationMs == 251_000)
    }

    @Test func reassigningAnImportedGameFillsInTheSong() throws {
        let id = try create(nil)
        let mine = SongRef(
            uri: "content://x", source: SongKind.document, title: "Song A", artist: "Artist A", fileName: "a.mp3",
            durationMs: 252_500)
        #expect(try games.reassignSong(id, mine) == Reassigned(others: 0, oldUri: nil))
        #expect(try games.list().first?.song?.uri == "content://x")
    }

    @Test func rowHasTheWholeChartForExport() throws {
        let id = try create(nil)
        #expect(try games.row(id)?.chartJson.isEmpty == false)
        #expect(try games.row("missing") == nil)
    }
}
