import Foundation
import GRDB

final class SqliteBackupSource: BackupSource {
    private static let header = Data("SQLite format 3\0".utf8)
    private static let maxNumber: Int64 = 1 << 53

    private let url: URL
    private var opened: DatabaseQueue?

    init(_ url: URL) { self.url = url }

    private func read<T>(_ body: (Database) throws -> T) throws -> T {
        let queue = try opened ?? DatabaseQueue(path: url.path)
        opened = queue
        return try queue.read(body)
    }

    private func int(_ sql: String) throws -> Int { try read { try Int.fetchOne($0, sql: sql) ?? 0 } }

    func hasSqliteHeader() -> Bool {
        guard let handle = try? FileHandle(forReadingFrom: url) else { return false }
        defer { try? handle.close() }
        return (try? handle.read(upToCount: Self.header.count)) == Self.header
    }

    func integrityOk() throws -> Bool { try read { try String.fetchOne($0, sql: "PRAGMA integrity_check") == "ok" } }

    func tableNames() throws -> Set<String> {
        try read { try String.fetchSet($0, sql: "SELECT name FROM sqlite_master WHERE type = 'table'") }
    }

    func settingsRowCount() throws -> Int { try int("SELECT COUNT(*) FROM settings") }
    func userVersion() throws -> Int { try int("PRAGMA user_version") }
    func gameCount() throws -> Int { try int("SELECT COUNT(*) FROM game") }

    func upgrade() throws {
        let queue = try opened ?? DatabaseQueue(path: url.path)
        opened = queue
        try queue.write { try RubatoDb.migrate($0) }
    }

    func exportedAt() throws -> Int64? {
        try read { try Int64.fetchOne($0, sql: "SELECT exported_at FROM backup_meta WHERE id = 1") }
    }

    /// SQLite keeps any value in any column, and a file can come without our CHECKs.
    func valuesOk() throws -> Bool {
        let schema = try RubatoDb(url: nil)
        return try read { db in
            for table in try schema.tableNames() {
                for column in try schema.read({ try $0.columns(in: table) }) {
                    let name = column.name.quotedDatabaseIdentifier
                    let fits =
                        switch column.type {
                        case "INTEGER": "typeof(\(name)) = 'integer' AND \(name) BETWEEN \(-Self.maxNumber) AND \(Self.maxNumber)"
                        case "BLOB": "typeof(\(name)) = 'blob'"
                        default: "typeof(\(name)) = 'text'"
                        }
                    let bad = "NOT (\(fits))" + (column.isNotNull ? "" : " AND \(name) IS NOT NULL")
                    if try Bool.fetchOne(db, sql: "SELECT EXISTS (SELECT 1 FROM \(table) WHERE \(bad))") != false {
                        return false
                    }
                }
            }
            return true
        }
    }

    func forEachLevel(_ body: (BackupLevel) throws -> Void) throws {
        try read { db in
            for (table, duration) in [("game", "song_duration_ms"), ("edit_draft", "NULL")] {
                let rows = try Row.fetchCursor(
                    db, sql: "SELECT chart_json, range_start_ms, range_end_ms, \(duration) AS duration FROM \(table)")
                while let row = try rows.next() {
                    try body(
                        BackupLevel(
                            chartJson: row["chart_json"], rangeStartMs: row["range_start_ms"],
                            rangeEndMs: row["range_end_ms"], songDurationMs: row["duration"]))
                }
            }
        }
    }

    func songUris() throws -> Set<String> {
        try read { try String.fetchSet($0, sql: "SELECT DISTINCT song_uri FROM game WHERE song_uri IS NOT NULL") }
    }

    /// Folds a write-ahead log back in, so the file is complete on its own.
    func close() throws {
        guard let opened else { return }
        try opened.writeWithoutTransaction { _ = try String.fetchOne($0, sql: "PRAGMA journal_mode = DELETE") }
        try opened.close()
        self.opened = nil
    }
}

/// A checked backup, waiting for the player to confirm.
public struct RestoreCandidate: Equatable, Sendable {
    public let file: URL
    public let gameCount: Int
    public let exportedAt: Int64?
    public let songUris: Set<String>
}

public enum BackupProblem: Sendable {
    case notBackup
    case corrupt
    case tooNew

    public var message: StringKey {
        switch self {
        case .notBackup: .s13_err_not_backup
        case .corrupt: .s13_err_corrupt
        case .tooNew: .s13_err_too_new
        }
    }
}

public struct BackupException: Error, Equatable {
    public let problem: BackupProblem
}

/// Exports and restores the whole database file. Calls touch the disk: use it off the main actor.
public struct BackupManager: Sendable {
    let db: RubatoDb
    let files: SongFiles
    let appVersion: String
    private let directory: URL

    init(db: RubatoDb, files: SongFiles, appVersion: String, directory: URL) {
        self.db = db
        self.files = files
        self.appVersion = appVersion
        self.directory = directory.appendingPathComponent("backup", isDirectory: true)
    }

    private func workFile(_ name: String) throws -> URL {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let url = directory.appendingPathComponent(name)
        try? FileManager.default.removeItem(at: url)
        return url
    }

    /// Writes a backup to a temporary file called `fileName`.
    func export(fileName: String, nowMs: Int64) throws -> URL {
        let target = try workFile(fileName)
        do {
            try db.snapshot(to: target)
            let queue = try DatabaseQueue(path: target.path)
            try queue.write {
                try $0.execute(
                    sql: "UPDATE backup_meta SET exported_at = ?, exported_app_version = ? WHERE id = 1",
                    arguments: [nowMs, appVersion])
            }
            try queue.close()
            return target
        } catch {
            try? FileManager.default.removeItem(at: target)
            throw error
        }
    }

    /// Copies the picked file and checks it. Throws `BackupException`.
    func inspect(_ source: URL) throws -> RestoreCandidate {
        let candidate = try workFile("candidate.db")
        do {
            try source.readingScoped { try FileManager.default.copyItem(at: $0, to: candidate) }
        } catch {
            throw BackupException(problem: .corrupt)
        }
        let reader = SqliteBackupSource(candidate)
        let verdict = BackupCheck.check(reader, appUserVersion: RubatoDb.userVersion)
        do {
            guard case .ok(let gameCount, let exportedAt) = verdict else {
                let problem: BackupProblem =
                    switch verdict {
                    case .notBackup: .notBackup
                    case .tooNew: .tooNew
                    default: .corrupt
                    }
                throw BackupException(problem: problem)
            }
            let songUris = try reader.songUris()
            try reader.close()
            return RestoreCandidate(
                file: candidate, gameCount: gameCount, exportedAt: exportedAt, songUris: songUris)
        } catch {
            try? reader.close()
            try? FileManager.default.removeItem(at: candidate)
            throw error as? BackupException ?? BackupException(problem: .corrupt)
        }
    }

    func discard(_ candidate: RestoreCandidate) { try? FileManager.default.removeItem(at: candidate.file) }

    /// Replaces everything with the backup and deletes the songs nothing uses any more.
    func restore(_ candidate: RestoreCandidate) throws {
        try db.replace(with: candidate.file)
        discard(candidate)
        files.removeUnused(keep: candidate.songUris, includingNew: true)
    }
}
