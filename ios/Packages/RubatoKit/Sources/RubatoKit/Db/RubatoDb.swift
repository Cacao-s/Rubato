import Foundation
import GRDB

/// The app database: one SQLite file with the same schema and `user_version` as Android.
///
/// `replace(with:)` swaps the whole file, so repositories keep a `RubatoDb`, never a connection.
public final class RubatoDb: Sendable {
    public static let fileName = "rubato.db"
    static let migrations = ["001_init", "002_phase2"]
    public static let userVersion = migrations.count

    public let url: URL?
    private let queue: Locked<DatabaseQueue>
    private let listener = Locked<(@Sendable () -> Void)?>(nil)
    private let version = Locked<Int64>(0)

    /// `url` nil opens an in-memory database.
    public init(url: URL?) throws {
        self.url = url
        queue = Locked(try Self.open(url))
    }

    /// Opens the database; a damaged file is moved aside and a new one takes its place.
    static func openOrReset(_ url: URL, nowMs: Int64) throws -> RubatoDb {
        do {
            return try RubatoDb(url: url)
        } catch let error as DatabaseError where [.SQLITE_CORRUPT, .SQLITE_NOTADB].contains(error.resultCode) {
            try FileManager.default.moveItem(atPath: url.path, toPath: "\(url.path).damaged-\(nowMs)")
            try? FileManager.default.removeItem(atPath: url.path + "-journal")
            return try RubatoDb(url: url)
        }
    }

    /// Goes up by one after every write.
    public var dataVersion: Int64 { version.withLock { $0 } }

    func onChange(_ body: (@Sendable () -> Void)?) { listener.withLock { $0 = body } }

    func bump() {
        version.withLock { $0 += 1 }
        listener.withLock { $0 }?()
    }

    func read<T>(_ body: (Database) throws -> T) throws -> T {
        try queue.withLock { $0 }.read(body)
    }

    func write<T>(_ body: (Database) throws -> T) throws -> T {
        try queue.withLock { $0 }.write(body)
    }

    func tableNames() throws -> Set<String> {
        try read { try String.fetchSet($0, sql: "SELECT name FROM sqlite_master WHERE type = 'table'") }
    }

    /// SQLite adds one to it for every transaction that wrote something, also across launches.
    func changeCounter() -> UInt32? {
        guard let url, let handle = try? FileHandle(forReadingFrom: url) else { return nil }
        defer { try? handle.close() }
        guard (try? handle.seek(toOffset: 24)) != nil, let bytes = try? handle.read(upToCount: 4), bytes.count == 4 else { return nil }
        return bytes.reduce(0) { $0 << 8 | UInt32($1) }
    }

    /// Writes a compacted copy of the database to `target`, which must not exist.
    public func snapshot(to target: URL) throws {
        try queue.withLock { $0 }.writeWithoutTransaction { db in
            try db.execute(sql: "VACUUM INTO ?", arguments: [target.path])
        }
    }

    /// Replaces the database file with a copy of `source`. On failure the old data stays.
    public func replace(with source: URL) throws {
        guard let url else { throw CocoaError(.fileWriteUnknown) }
        let staged = URL(fileURLWithPath: url.path + ".restoring")
        try? FileManager.default.removeItem(at: staged)
        try FileManager.default.copyItem(at: source, to: staged)
        defer { try? FileManager.default.removeItem(at: staged) }
        try queue.withLock { current in
            try current.close()
            do {
                for suffix in ["-wal", "-shm", "-journal"] {
                    try? FileManager.default.removeItem(atPath: url.path + suffix)
                }
                guard rename(staged.path, url.path) == 0 else {
                    throw POSIXError(POSIXErrorCode(rawValue: errno) ?? .EIO)
                }
            } catch {
                current = try Self.open(url)
                throw error
            }
            current = try Self.open(url)
        }
        bump()
    }

    private static func open(_ url: URL?) throws -> DatabaseQueue {
        var configuration = Configuration()
        configuration.foreignKeysEnabled = true
        let opened: DatabaseQueue
        if let url {
            try FileManager.default.createDirectory(
                at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            opened = try DatabaseQueue(path: url.path, configuration: configuration)
        } else {
            opened = try DatabaseQueue(configuration: configuration)
        }
        try opened.writeWithoutTransaction { db in
            _ = try String.fetchOne(db, sql: "PRAGMA journal_mode = DELETE")
        }
        try opened.write { try migrate($0) }
        return opened
    }

    static func script(_ name: String) -> URL? { Bundle.module.url(forResource: name, withExtension: "sql") }

    /// Brings a database of an older version of the app up to `version`.
    static func migrate(_ db: Database, to version: Int = userVersion) throws {
        let current = try Int.fetchOne(db, sql: "PRAGMA user_version") ?? 0
        if current >= version { return }
        for name in migrations[current..<version] {
            guard let url = script(name) else { throw CocoaError(.fileNoSuchFile) }
            try db.execute(sql: String(contentsOf: url, encoding: .utf8))
        }
        try db.execute(sql: "PRAGMA user_version = \(version)")
    }
}
