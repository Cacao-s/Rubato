import Foundation
import GRDB
import RubatoCore
import RubatoEditing
import Testing

@testable import RubatoKit

struct BackupCheckTests {
    struct Unreadable: Error {}

    struct FakeSource: BackupSource {
        var header = true
        var integrity = true
        var tables = BackupCheck.requiredTables
        var settingsRows = 1
        var version = 1
        var games = 3
        var exported: Int64? = 1_766_313_000_000
        var values = true
        var levels = [level()]
        var failOnRead = false

        func hasSqliteHeader() -> Bool { header }
        func integrityOk() throws -> Bool {
            if failOnRead { throw Unreadable() }
            return integrity
        }
        func tableNames() -> Set<String> { tables }
        func settingsRowCount() -> Int { settingsRows }
        func userVersion() -> Int { version }
        func gameCount() -> Int { games }
        func exportedAt() -> Int64? { exported }
        func valuesOk() -> Bool { values }
        func upgrade() {}
        func forEachLevel(_ body: (BackupLevel) throws -> Void) throws { try levels.forEach(body) }
    }

    static func level(
        _ start: Int64 = DemoChart.rangeStartMs, _ end: Int64 = DemoChart.rangeEndMs, duration: Int64? = 200_000,
        chart: String = ChartJson.encode(DemoChart.build())
    ) -> BackupLevel {
        BackupLevel(chartJson: chart, rangeStartMs: start, rangeEndMs: end, songDurationMs: duration)
    }

    private func check(_ source: FakeSource, appVersion: Int = 1) -> BackupVerdict {
        BackupCheck.check(source, appUserVersion: appVersion)
    }

    @Test func goodBackupReportsGameCountAndExportTime() {
        #expect(check(FakeSource()) == .ok(gameCount: 3, exportedAt: 1_766_313_000_000))
        #expect(check(FakeSource(games: 0, exported: nil, levels: [])) == .ok(gameCount: 0, exportedAt: nil))
    }

    @Test func notSqliteIsNotABackup() {
        #expect(check(FakeSource(header: false)) == .notBackup)
    }

    @Test func failedIntegrityOrUnreadableIsCorrupt() {
        #expect(check(FakeSource(integrity: false)) == .corrupt)
        #expect(check(FakeSource(failOnRead: true)) == .corrupt)
    }

    @Test func missingTableOrWrongSettingsRowsIsNotABackup() {
        #expect(check(FakeSource(tables: BackupCheck.requiredTables.subtracting(["backup_meta"]))) == .notBackup)
        #expect(check(FakeSource(settingsRows: 0)) == .notBackup)
        #expect(check(FakeSource(settingsRows: 2)) == .notBackup)
    }

    @Test func userVersionBelowOneIsNotABackupAndNewerIsTooNew() {
        #expect(check(FakeSource(version: 0)) == .notBackup)
        #expect(check(FakeSource(version: 2)) == .tooNew)
        #expect(check(FakeSource(), appVersion: 2) == .ok(gameCount: 3, exportedAt: 1_766_313_000_000))
    }

    @Test func unreadableChartIsCorrupt() {
        #expect(check(FakeSource(levels: [Self.level(chart: "{not json")])) == .corrupt)
    }

    /// Milliseconds become microseconds and frames on every start of the app, so a huge one would stop it for good.
    @Test(arguments: [
        level(duration: .max), level(duration: 0), level(duration: -1), level(duration: 1_000_000_001),
        level(0, .max), level(.max - 60_000, .max), level(-1, 60_000), level(0, 9_999), level(0, 300_001),
        level(.max - 60_000, .max, duration: nil), level(0, .max, duration: nil),
        level(900_000, 960_000),
    ])
    func timesOutOfRangeAreCorrupt(_ level: BackupLevel) {
        #expect(check(FakeSource(levels: [Self.level(), level])) == .corrupt)
    }

    @Test func aDraftMayStillLackNotes() {
        var chart = DemoChart.build()
        chart.notes = []
        let empty = ChartJson.encode(chart)
        #expect(check(FakeSource(levels: [Self.level(duration: nil, chart: empty)])) != .corrupt)
        #expect(check(FakeSource(levels: [Self.level(chart: empty)])) == .corrupt)
    }

    @Test func valuesOfTheWrongTypeAreCorrupt() {
        #expect(check(FakeSource(values: false)) == .corrupt)
    }

    @Test func orderIsHeaderThenIntegrityThenTablesThenVersion() {
        #expect(check(FakeSource(header: false, integrity: false)) == .notBackup)
        #expect(check(FakeSource(integrity: false, tables: [])) == .corrupt)
        #expect(check(FakeSource(tables: [], version: 9)) == .notBackup)
    }
}

struct BackupManagerTests {
    private let folder: TemporaryFolder
    private let db: RubatoDb
    private let games: GameRepository
    private let files: SongFiles
    private let manager: BackupManager

    init() throws {
        folder = try TemporaryFolder()
        db = try RubatoDb(url: folder.url.appendingPathComponent("rubato.db"))
        games = GameRepository(db)
        files = SongFiles(root: folder.url, resources: Repo.assets, library: EmptySongLibrary())
        manager = BackupManager(
            db: db, files: files, appVersion: "1.0.0", directory: folder.url.appendingPathComponent("tmp"))
    }

    private func uri(_ n: Int) -> String { "content://media/external/audio/media/\(n)" }

    private func addGames(_ numbers: Int..., to repository: GameRepository? = nil) throws {
        for n in numbers {
            try (repository ?? games).create(
                SongRef(
                    uri: uri(n), source: SongKind.mediaStore, title: "Song \(n)", artist: "Artist",
                    fileName: "s\(n).mp3", durationMs: 200_000),
                rangeStartMs: DemoChart.rangeStartMs, rangeEndMs: DemoChart.rangeEndMs, chart: DemoChart.build(),
                nowMs: 1)
        }
    }

    private func export(_ name: String, nowMs: Int64 = 1000) throws -> URL {
        let written = try manager.export(fileName: "\(name).rubatobackup", nowMs: nowMs)
        let kept = folder.url.appendingPathComponent(written.lastPathComponent)
        try FileManager.default.moveItem(at: written, to: kept)
        return kept
    }

    private func problem(_ url: URL) throws -> BackupProblem? {
        do {
            _ = try manager.inspect(url)
            return nil
        } catch let error as BackupException {
            return error.problem
        }
    }

    private func query<T: DatabaseValueConvertible>(_ url: URL, _ sql: String) throws -> T? {
        var configuration = Configuration()
        configuration.readonly = true
        return try DatabaseQueue(path: url.path, configuration: configuration).read { try T.fetchOne($0, sql: sql) }
    }

    @Test func exportThenInspectReportsGameCountAndExportTime() throws {
        try addGames(1, 2)
        let candidate = try manager.inspect(export("a", nowMs: 1_766_313_000_000))
        #expect(candidate.gameCount == 2)
        #expect(candidate.exportedAt == 1_766_313_000_000)
        #expect(candidate.songUris == [uri(1), uri(2)])
        manager.discard(candidate)
        #expect(!FileManager.default.fileExists(atPath: candidate.file.path))
    }

    @Test func exportWithNoGamesStillWorks() throws {
        #expect(try manager.inspect(export("empty")).gameCount == 0)
    }

    @Test func restoreReplacesEverything() throws {
        try addGames(1, 2)
        try DbGameSettingsStore(db).save(GameSettings(language: .en, themeId: "theme_2", hitSound: false))
        let file = try export("b")
        for game in try games.list() { try games.delete(game.id) }
        try addGames(3)
        try DbGameSettingsStore(db).save(GameSettings())
        #expect(try games.count() == 1)

        let candidate = try manager.inspect(file)
        try manager.restore(candidate)

        #expect(!FileManager.default.fileExists(atPath: candidate.file.path))
        #expect(Set(try games.list().compactMap { $0.song?.uri }) == [uri(1), uri(2)])
        #expect(DbGameSettingsStore(db).load().themeId == "theme_2")
        try addGames(4)
        #expect(try games.count() == 3)
    }

    @Test func restoreDeletesSongsTheBackupDoesNotUse() throws {
        let song = folder.url.appendingPathComponent("x.mp3")
        try Data("x".utf8).write(to: song)
        let copy = try files.importFile(song)
        try manager.restore(manager.inspect(export("c")))
        #expect(!files.isReadable(copy))
    }

    @Test func notABackupAndCorruptAndTooNewLeaveDataUntouched() throws {
        try addGames(1)
        #expect(try problem(folder.file("text.rubatobackup", "hello")) == .notBackup)

        let good = try export("good")
        let bytes = try Data(contentsOf: good)
        let truncated = folder.url.appendingPathComponent("truncated.rubatobackup")
        try bytes.prefix(bytes.count / 2).write(to: truncated)
        #expect(try problem(truncated) == .corrupt)

        let newer = folder.url.appendingPathComponent("newer.rubatobackup")
        try FileManager.default.copyItem(at: good, to: newer)
        try DatabaseQueue(path: newer.path).write { try $0.execute(sql: "PRAGMA user_version = 99") }
        #expect(try problem(newer) == .tooNew)

        let other = folder.url.appendingPathComponent("other.db")
        try DatabaseQueue(path: other.path).write { try $0.execute(sql: "CREATE TABLE t (x INTEGER)") }
        #expect(try problem(other) == .notBackup)

        #expect(try games.count() == 1)
        #expect(!FileManager.default.fileExists(atPath: folder.url.path + "/tmp/backup/candidate.db"))
    }

    @Test(arguments: [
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
        "ALTER TABLE game DROP COLUMN difficulty",
    ])
    func aBackupWithImpossibleValuesIsRefused(_ change: String) throws {
        try addGames(1)
        let file = try export("bad")
        #expect(try problem(file) == nil)
        try DatabaseQueue(path: file.path).writeWithoutTransaction {
            try $0.execute(sql: "PRAGMA ignore_check_constraints = ON")
            try $0.execute(sql: change)
        }
        #expect(try problem(file) == .corrupt)
        #expect(try games.count() == 1)
    }

    @Test func theDemoLevelAndItsDraftAreAccepted() throws {
        let chart = try DemoSong.loadChart(Repo.assets)
        let id = try games.create(
            SongRef(
                uri: DemoSongRef.uri, source: SongKind.asset, title: DemoSong.title, artist: DemoSong.artist,
                fileName: "demo-song.mp3", durationMs: DemoSong.durationMs),
            rangeStartMs: DemoSong.rangeStartMs, rangeEndMs: DemoSong.rangeEndMs, chart: chart, nowMs: 1)
        try DbEditDraftStore(db).save(
            EditDraft(
                gameId: id, baseChartRev: 1, rangeStartMs: 10_000, rangeEndMs: 60_000, chart: chart, savedAtMs: 2))
        #expect(try problem(export("demo")) == nil)
    }

    @Test func aBackupOfTheFirstVersionIsUpgradedBeforeItIsRestored() throws {
        let file = folder.url.appendingPathComponent("first.rubatobackup")
        try DatabaseQueue(path: file.path).write { db in
            try RubatoDb.migrate(db, to: 1)
            try db.execute(
                sql: """
                    INSERT INTO game (id, song_duration_ms, range_start_ms, range_end_ms, chart_json, difficulty, tap_count,
                      hold_count, line_count, max_simul, derived_version, created_at)
                      VALUES ('g', 200000, ?, ?, ?, 42, 1, 0, 0, 1, 1, 5)
                    """,
                arguments: [DemoChart.rangeStartMs, DemoChart.rangeEndMs, ChartJson.encode(DemoChart.build())])
            try db.execute(sql: "INSERT INTO best_record VALUES ('g', 912345, 'a', 77, 3)")
        }
        try manager.restore(manager.inspect(file))
        #expect(try games.list().map(\.best?.score) == [912_345])
        #expect(try query(file, "PRAGMA user_version") == 1, "the picked file stays as it was")
        try DatabaseQueue(path: file.path).writeWithoutTransaction {
            try $0.execute(sql: "PRAGMA ignore_check_constraints = ON; UPDATE best_record SET score = 'high'")
        }
        #expect(try problem(file) == .corrupt)
    }

    /// What Android checks before it accepts a backup, plus a file that stands on its own.
    @Test func exportIsAFileAndroidCanRead() throws {
        try addGames(1)
        let file = try export("v")
        #expect(try query(file, "PRAGMA user_version") == 2)
        #expect(try query(file, "PRAGMA integrity_check") == "ok")
        #expect(try query(file, "PRAGMA journal_mode") == "delete")
        #expect(try query(file, "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table'") == BackupCheck.requiredTables.count + 2)
        #expect(try query(file, "SELECT exported_app_version FROM backup_meta") == "1.0.0")
        #expect(try Data(contentsOf: file)[18...19] == Data([1, 1]), "a WAL header would ask for a -wal file")
        #expect(try problem(file) == nil)
    }

    /// Android keeps its database in WAL mode and adds a table of its own.
    @Test func androidBackupIsRestored() throws {
        let source = folder.url.appendingPathComponent("android.db")
        let android = try RubatoDb(url: source)
        try addGames(7, 8, to: GameRepository(android))
        let raw = try DatabaseQueue(path: source.path)
        try raw.write {
            try $0.execute(sql: "CREATE TABLE android_metadata (locale TEXT); INSERT INTO android_metadata VALUES('zh_TW')")
        }
        try raw.writeWithoutTransaction { _ = try String.fetchOne($0, sql: "PRAGMA journal_mode = WAL") }
        try raw.close()
        #expect(try Data(contentsOf: source)[18] == 2)

        try addGames(1)
        try manager.restore(manager.inspect(source))
        #expect(Set(try games.list().compactMap { $0.song?.uri }) == [uri(7), uri(8)])
        #expect(try games.list().allSatisfy { !files.isReadable($0.song?.uri) })
        #expect(try Data(contentsOf: folder.url.appendingPathComponent("rubato.db"))[18] == 1)
        #expect(!FileManager.default.fileExists(atPath: folder.url.path + "/rubato.db-wal"))
    }
}

struct LevelTransferTests {
    private let folder: TemporaryFolder
    private let games: GameRepository
    private let transfer: LevelTransfer
    private let id: String

    init() throws {
        folder = try TemporaryFolder()
        games = GameRepository(try RubatoDb(url: nil))
        transfer = LevelTransfer(games: games, appVersion: "1.0.0", directory: folder.url)
        id = try games.create(
            SongRef(
                uri: "ipod-library:9", source: SongKind.mediaStore, title: "Song Z", artist: "Artist Z",
                fileName: "z.mp3", durationMs: 200_000),
            rangeStartMs: DemoChart.rangeStartMs, rangeEndMs: DemoChart.rangeEndMs, chart: DemoChart.build(), nowMs: 1)
    }

    @Test func buildWriteAndReadBack() throws {
        let built = try #require(try transfer.build(id, nowMs: 1234))
        #expect(built.fileName == "Song Z.rubato")
        let level = try transfer.read(transfer.writeShared(built))
        #expect(level.song.title == "Song Z")
        #expect(level.song.durationMs == 200_000)
        #expect(level.rangeEndMs == DemoChart.rangeEndMs)
        #expect(level.exportedAt == 1234)
        #expect(!String(decoding: built.bytes, as: UTF8.self).contains("ipod-library"), "the friend cannot use my song")
        #expect(try transfer.build("missing", nowMs: 1) == nil)
    }

    @Test func onlyTheLastSharedFileStays() throws {
        let first = try transfer.writeShared(BuiltLevel(fileName: "a.rubato", bytes: Data()))
        let second = try transfer.writeShared(BuiltLevel(fileName: "b.rubato", bytes: Data()))
        #expect(!FileManager.default.fileExists(atPath: first.path))
        #expect(FileManager.default.fileExists(atPath: second.path))
    }

    @Test func readingAJunkFileIsReportedAsNotALevel() throws {
        for url in [try folder.file("junk.rubato", "nope"), folder.url.appendingPathComponent("missing.rubato")] {
            let error = #expect(throws: LevelFileException.self) { try transfer.read(url) }
            #expect(error?.problem == .notLevel)
        }
    }
}
