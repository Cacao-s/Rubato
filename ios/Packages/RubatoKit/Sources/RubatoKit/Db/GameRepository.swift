import Foundation
import GRDB
import RubatoCore

/// A whole row of `game`, chart included.
public struct GameRow: Codable, Equatable, Sendable, FetchableRecord, PersistableRecord {
    public static let databaseTableName = "game"

    public var id: String
    public var songUri: String?
    public var songSource: String?
    public var songTitle: String?
    public var songArtist: String?
    public var songFileName: String?
    public var songDurationMs: Int64
    public var rangeStartMs: Int64
    public var rangeEndMs: Int64
    public var chartJson: String
    public var chartRev: Int
    public var difficulty: Int
    public var tapCount: Int
    public var holdCount: Int
    public var lineCount: Int
    public var maxSimul: Int
    public var derivedVersion: Int
    public var createdAt: Int64
    public var lastPlayedAt: Int64?

    enum CodingKeys: String, CodingKey {
        case id
        case songUri = "song_uri"
        case songSource = "song_source"
        case songTitle = "song_title"
        case songArtist = "song_artist"
        case songFileName = "song_file_name"
        case songDurationMs = "song_duration_ms"
        case rangeStartMs = "range_start_ms"
        case rangeEndMs = "range_end_ms"
        case chartJson = "chart_json"
        case chartRev = "chart_rev"
        case difficulty
        case tapCount = "tap_count"
        case holdCount = "hold_count"
        case lineCount = "line_count"
        case maxSimul = "max_simul"
        case derivedVersion = "derived_version"
        case createdAt = "created_at"
        case lastPlayedAt = "last_played_at"
    }
}

public struct Reassigned: Equatable, Sendable {
    public let others: Int
    public let oldUri: String?
}

/// Reads and writes games. Every call touches the disk: use it off the main actor.
public final class GameRepository: Sendable {
    let db: RubatoDb

    public init(_ db: RubatoDb) { self.db = db }

    public var dataVersion: Int64 { db.dataVersion }

    func bumpExternal() { db.bump() }

    public func list() throws -> [GameListItem] {
        try db.read { db in
            try Row.fetchAll(
                db,
                sql: """
                    SELECT g.id, g.song_uri, g.song_source, g.song_title, g.song_artist, g.song_file_name,
                      g.song_duration_ms, g.range_start_ms, g.range_end_ms, g.chart_rev, g.difficulty, g.tap_count,
                      g.hold_count, g.line_count, g.max_simul, g.created_at, g.last_played_at,
                      b.score AS best_score, b.rank AS best_rank, b.max_combo AS best_max_combo,
                      b.score_chart_rev AS best_chart_rev
                    FROM game g LEFT JOIN best_record b ON b.game_id = g.id
                    """
            ).map(Self.item)
        }
    }

    private static func item(_ row: Row) -> GameListItem {
        let label = SongLabel(
            title: row["song_title"], artist: row["song_artist"], fileName: row["song_file_name"],
            durationMs: row["song_duration_ms"])
        let uri: String? = row["song_uri"]
        let score: Int64? = row["best_score"]
        return GameListItem(
            id: row["id"],
            song: uri.map {
                SongRef(
                    uri: $0, source: row["song_source"] ?? "", title: label.title, artist: label.artist,
                    fileName: label.fileName, durationMs: label.durationMs)
            },
            rangeStartMs: row["range_start_ms"], rangeEndMs: row["range_end_ms"], chartRev: row["chart_rev"],
            difficulty: row["difficulty"], tapCount: row["tap_count"], holdCount: row["hold_count"],
            lineCount: row["line_count"], maxSimul: row["max_simul"], createdAt: row["created_at"],
            lastPlayedAt: row["last_played_at"],
            best: score.map {
                BestRecord(
                    score: $0, rank: (row["best_rank"] as String?).flatMap(Rank.init(rawValue:)),
                    maxCombo: row["best_max_combo"] ?? 0, scoreChartRev: row["best_chart_rev"] ?? 1)
            },
            label: label)
    }

    public func count() throws -> Int {
        try db.read { try Int.fetchOne($0, sql: "SELECT COUNT(*) FROM game") ?? 0 }
    }

    public func row(_ id: String) throws -> GameRow? {
        try db.read { try GameRow.fetchOne($0, sql: "SELECT * FROM game WHERE id = ?", arguments: [id]) }
    }

    public func chart(_ id: String) throws -> StoredChart? {
        try db.read { try Self.chart($0, id) }
    }

    static func chart(_ db: Database, _ id: String) throws -> StoredChart? {
        try Row.fetchOne(db, sql: "SELECT chart_json, chart_rev FROM game WHERE id = ?", arguments: [id]).map {
            StoredChart(chartJson: $0["chart_json"], chartRev: $0["chart_rev"])
        }
    }

    @discardableResult
    public func create(
        _ song: SongRef?, rangeStartMs: Int64, rangeEndMs: Int64, chart: Chart, nowMs: Int64,
        id: String = UUID().uuidString.lowercased(), label: SongLabel? = nil
    ) throws -> String {
        let derived = GameDerived.of(chart, rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs)
        let names =
            song.map { SongLabel(title: $0.title, artist: $0.artist, fileName: $0.fileName, durationMs: $0.durationMs) }
            ?? label
        let row = GameRow(
            id: id, songUri: song?.uri, songSource: song?.source, songTitle: names?.title, songArtist: names?.artist,
            songFileName: names?.fileName, songDurationMs: names?.durationMs ?? rangeEndMs,
            rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs, chartJson: ChartJson.encode(chart), chartRev: 1,
            difficulty: derived.difficulty, tapCount: derived.tap, holdCount: derived.hold, lineCount: derived.line,
            maxSimul: derived.maxSimul, derivedVersion: Difficulty.formulaVersion, createdAt: nowMs, lastPlayedAt: nil)
        try insert(row)
        return id
    }

    func insert(_ row: GameRow) throws {
        try db.write { try row.insert($0) }
        db.bump()
    }

    public func markPlayed(_ id: String, nowMs: Int64) throws {
        try db.write { try $0.execute(sql: "UPDATE game SET last_played_at = ? WHERE id = ?", arguments: [nowMs, id]) }
        db.bump()
    }

    /// Deletes the game with its best record and draft. Returns the song it used.
    @discardableResult
    public func delete(_ id: String) throws -> String? {
        let uri = try db.write { db in
            let uri = try Self.songUri(db, id)
            try db.execute(sql: "DELETE FROM game WHERE id = ?", arguments: [id])
            return uri
        }
        db.bump()
        return uri
    }

    public func usageOf(_ songUri: String) throws -> Int {
        try db.read { try Self.usage($0, songUri) }
    }

    public func songUris() throws -> Set<String> {
        try db.read { try String.fetchSet($0, sql: "SELECT DISTINCT song_uri FROM game WHERE song_uri IS NOT NULL") }
    }

    /// Points the game at `song`, together with every other game that used the same file.
    public func reassignSong(_ id: String, _ song: SongRef) throws -> Reassigned {
        let result = try db.write { db in
            let oldUri = try Self.songUri(db, id)
            let set = """
                UPDATE game SET song_uri = ?, song_source = ?, song_title = ?, song_artist = ?, song_file_name = ?,
                  song_duration_ms = ?
                """
            let values: StatementArguments = [
                song.uri, song.source, song.title, song.artist, song.fileName, song.durationMs,
            ]
            guard let oldUri else {
                try db.execute(sql: set + " WHERE id = ?", arguments: values + [id])
                return Reassigned(others: 0, oldUri: nil)
            }
            let others = max(try Self.usage(db, oldUri) - 1, 0)
            try db.execute(sql: set + " WHERE song_uri = ?", arguments: values + [oldUri])
            return Reassigned(others: others, oldUri: oldUri)
        }
        db.bump()
        return result
    }

    private static func songUri(_ db: Database, _ id: String) throws -> String? {
        try String.fetchOne(db, sql: "SELECT song_uri FROM game WHERE id = ?", arguments: [id])
    }

    private static func usage(_ db: Database, _ uri: String) throws -> Int {
        try Int.fetchOne(db, sql: "SELECT COUNT(*) FROM game WHERE song_uri = ?", arguments: [uri]) ?? 0
    }
}
