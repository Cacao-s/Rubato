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
        #expect(tables == BackupCheck.requiredTables.union(["play_record", "background_image"]))
        #expect(try db.read { try Int.fetchOne($0, sql: "PRAGMA user_version") } == 2)
        #expect(try FileManager.default.contentsOfDirectory(atPath: folder.url.path) == ["rubato.db"])
    }

    /// Version 1 is what 1.0 of both platforms wrote.
    private func firstVersion(_ url: URL) throws {
        try DatabaseQueue(path: url.path).write { db in
            try RubatoDb.migrate(db, to: 1)
            try db.execute(
                sql: """
                    INSERT INTO game (id, song_duration_ms, range_start_ms, range_end_ms, chart_json, difficulty, tap_count,
                      hold_count, line_count, max_simul, derived_version, created_at)
                      VALUES ('g', 200000, 0, 90000, '{}', 42, 1, 0, 0, 1, 1, 5);
                    INSERT INTO best_record VALUES ('g', 912345, 'a', 77, 3);
                    UPDATE settings SET hit_sound = 0, theme_id = 'theme_2';
                    """)
        }
    }

    @Test func aDatabaseOfTheFirstVersionKeepsItsRecordsAsNormalSpeed() throws {
        let folder = try TemporaryFolder()
        let url = folder.url.appendingPathComponent("rubato.db")
        try firstVersion(url)
        let db = try RubatoDb(url: url)
        let game = try #require(try GameRepository(db).list().first)
        #expect(game.bests == [.normal: BestRecord(score: 912_345, rank: .a, maxCombo: 77, scoreChartRev: 3)])
        #expect(game.speed == .normal && game.ownSpeed == nil)
        #expect(DbGameSettingsStore(db).load() == GameSettings(themeId: "theme_2", hitSound: false))
        #expect(try PlayRecordRepository(db).list().isEmpty)
    }

    @Test func anUpgradedDatabaseHasTheTablesOfANewOne() throws {
        let folder = try TemporaryFolder()
        let url = folder.url.appendingPathComponent("rubato.db")
        try firstVersion(url)
        let (old, new) = (try RubatoDb(url: url), try RubatoDb(url: nil))
        for table in try new.tableNames() {
            let columns = { (db: Database) in try db.columns(in: table).map { "\($0)" } }
            #expect(try old.read(columns) == new.read(columns), "\(table)")
        }
        let indexes = { (db: Database) in try String.fetchSet(db, sql: "SELECT name FROM sqlite_master WHERE type = 'index'") }
        #expect(try old.read(indexes) == new.read(indexes))
        #expect(try old.read { try String.fetchOne($0, sql: "PRAGMA integrity_check") } == "ok")
        #expect(try old.read { try Row.fetchAll($0, sql: "PRAGMA foreign_key_check") }.isEmpty)
    }

    /// iOS 15: GRDB on SQLite 3.37.0 answers "SQL logic error", and the app no longer opens its data. Newer systems accept it.
    @Test func noMigrationAddsAColumnWithACheck() throws {
        for name in RubatoDb.migrations {
            let sql = try String(contentsOf: #require(RubatoDb.script(name)), encoding: .utf8)
            let added = sql.components(separatedBy: ";").filter { $0.contains("ADD COLUMN") }
            #expect(added.allSatisfy { !$0.contains("CHECK") }, "\(name)")
        }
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
        try best.record(id, .normal, summary(900_000), nowMs: 1)
        try DbEditDraftStore(db).save(draft(id, end: end, savedAt: 7))
        #expect(try games.delete(id) == "content://a")
        #expect(try games.list().isEmpty)
        #expect(try best.get(id, .normal) == nil)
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
        #expect(try best.record(id, .normal, summary(900_000, 50), nowMs: 1)?.outcome == .first)
        #expect(try best.record(id, .normal, summary(800_000, 80), nowMs: 1)?.outcome == .unchanged)
        #expect(try best.get(id, .normal)?.score == 900_000)
        #expect(try best.get(id, .normal)?.maxCombo == 80)
        let higher = try #require(try best.record(id, .normal, summary(950_000, 10), nowMs: 1))
        #expect(higher.outcome == .newRecord)
        #expect(higher.previous?.score == 900_000)
        #expect(try best.get(id, .normal)?.rank == .s)
        #expect(try best.get(id, .normal)?.maxCombo == 80)
        #expect(try games.list().first?.chartChanged == false)
    }

    @Test func chartChangedAfterSaveThenClearedByEqualScore() throws {
        let id = try create(song("content://a"))
        try best.record(id, .normal, summary(1_000_000), nowMs: 1)
        let notes = chart.playableNotes(rangeStartMs: start, rangeEndMs: end)
        _ = try DbChartStore(db, games).save(
            ChartSave(
                gameId: id, chart: chart, rangeStartMs: start, rangeEndMs: end, difficulty: 20,
                counts: ChartStats.counts(notes), maxSimultaneous: 1))
        #expect(try games.list().first?.chartChanged == true)
        #expect(try best.record(id, .normal, summary(1_000_000), nowMs: 1)?.outcome == .refreshed)
        #expect(try games.list().first?.chartChanged == false)
    }

    @Test func everySpeedHasItsOwnBestRecord() throws {
        let id = try create(song("content://a"))
        try best.record(id, .normal, summary(900_000), nowMs: 1)
        #expect(try best.record(id, .double, summary(700_000), nowMs: 2)?.outcome == .first)
        #expect(try best.get(id, .normal)?.score == 900_000)
        #expect(try games.list()[0].best?.score == 900_000)
        try games.setSpeed(id, .double)
        #expect(try games.list()[0].best?.score == 700_000)
        try games.setSpeed(id, .fast)
        #expect(try games.list()[0].best == nil)
        #expect(try games.list()[0].bests.count == 2)
        #expect(try best.exists(id))
    }

    @Test func aGameWithoutASpeedOfItsOwnFollowsTheSettings() throws {
        let id = try create(song("content://a"))
        try DbGameSettingsStore(db).save(GameSettings(speed: .fast))
        #expect(try games.list()[0].speed == .fast)
        #expect(try games.list()[0].ownSpeed == nil)
        try games.setSpeed(id, .normal)
        #expect(try games.list()[0].speed == .normal)
        try games.setSpeed(id, nil)
        #expect(try games.list()[0].speed == .fast)
    }

    @Test func everyFinishedGameIsKeptNewestFirst() throws {
        let a = try create(song("content://a", "A"))
        let b = try create(song("content://b", "B"))
        let records = PlayRecordRepository(db)
        let worse = ScoreSummary(score: 500_000, rank: .c, maxCombo: 9, perfect: 4, great: 3, good: 2, miss: 1)
        try best.record(a, .normal, summary(900_000), nowMs: 10)
        try best.record(b, .double, worse, nowMs: 30)
        try best.record(a, .normal, worse, nowMs: 20)
        #expect(try records.list().map(\.playedAt) == [30, 20, 10])
        #expect(try records.list(a).map(\.playedAt) == [20, 10])
        let latest = try #require(try records.list().first)
        #expect(latest.summary == worse && latest.speed == .double && latest.label.title == "B")
        try games.delete(a)
        #expect(try records.list().map(\.gameId) == [b])
    }

    @Test func theBackgroundPictureIsReplacedAndDeleted() throws {
        let store = BackgroundStore(db)
        #expect(try store.load() == nil)
        try store.save(Data([1, 2]))
        try store.save(Data([3]))
        #expect(try store.load() == Data([3]))
        try store.delete()
        #expect(try store.load() == nil)
    }

    @Test func settingsDefaultsAndRoundTrip() throws {
        let store = DbGameSettingsStore(db)
        #expect(store.load() == GameSettings())
        let changed = GameSettings(
            language: .en, themeId: "night", hitSound: false, hitSoundBluetooth: true, uiSound: false, speed: .fast,
            haptic: false, background: BackgroundSettings(on: true, dim: 10, blur: 90))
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
