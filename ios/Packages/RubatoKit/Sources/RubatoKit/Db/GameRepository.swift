import Foundation
import GRDB
import RubatoCore
import RubatoEditing
import RubatoGenerator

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
    /// Nil plays at the speed of the settings.
    public var speed: Int?
    public var songPrint: String?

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
        case speed
        case songPrint = "song_print"
    }
}

extension GameRow {
    func level() throws -> EditState { EditState(try ChartJson.decode(chartJson), rangeStartMs, rangeEndMs) }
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
            var bests: [String: [PlaySpeed: BestRecord]] = [:]
            for row in try Row.fetchAll(db, sql: "SELECT * FROM best_record") {
                guard let speed = PlaySpeed(rawValue: row["speed"]) else { continue }
                bests[row["game_id"], default: [:]][speed] = BestRecord(row)
            }
            let speed = try Int.fetchOne(db, sql: "SELECT speed FROM settings WHERE id = 1").flatMap(PlaySpeed.init(rawValue:))
            return try Row.fetchAll(
                db,
                sql: """
                    SELECT id, song_uri, song_source, song_title, song_artist, song_file_name, song_duration_ms,
                      range_start_ms, range_end_ms, chart_rev, difficulty, tap_count, hold_count, line_count, max_simul,
                      created_at, last_played_at, speed
                    FROM game
                    """
            ).map { Self.item($0, bests[$0["id"]] ?? [:], speed ?? .normal) }
        }
    }

    private static func item(_ row: Row, _ bests: [PlaySpeed: BestRecord], _ defaultSpeed: PlaySpeed) -> GameListItem {
        let label = SongLabel(
            title: row["song_title"], artist: row["song_artist"], fileName: row["song_file_name"],
            durationMs: row["song_duration_ms"])
        let uri: String? = row["song_uri"]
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
            bests: bests, ownSpeed: (row["speed"] as Int?).flatMap(PlaySpeed.init(rawValue:)),
            defaultSpeed: defaultSpeed, label: label)
    }

    public func count() throws -> Int {
        try db.read { try Int.fetchOne($0, sql: "SELECT COUNT(*) FROM game") ?? 0 }
    }

    /// Whether there is more than the demo level as it was shipped.
    func hasPlayersOwn() throws -> Bool {
        try db.read {
            try Bool.fetchOne($0, sql: "SELECT EXISTS (SELECT 1 FROM game WHERE song_uri IS NOT ? OR chart_rev > 1)", arguments: [DemoSongRef.uri])
                ?? false
        }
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
        id: String = UUID().uuidString.lowercased(), label: SongLabel? = nil, print: SongPrint? = nil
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
            maxSimul: derived.maxSimul, derivedVersion: Difficulty.formulaVersion, createdAt: nowMs, lastPlayedAt: nil,
            songPrint: print?.text)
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

    /// Nil goes back to the speed of the settings.
    public func setSpeed(_ id: String, _ speed: PlaySpeed?) throws {
        try db.write { try $0.execute(sql: "UPDATE game SET speed = ? WHERE id = ?", arguments: [speed?.rawValue, id]) }
        db.bump()
    }

    /// Deletes the game with its records and draft. Returns the song it used.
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

    public func songPrint(_ id: String) throws -> SongPrint? {
        try db.read { try String.fetchOne($0, sql: "SELECT song_print FROM game WHERE id = ?", arguments: [id]) }
            .flatMap(SongPrint.init(text:))
    }

    /// Nothing on screen shows it, so the list is not read again.
    public func setSongPrint(_ id: String, _ print: SongPrint) throws {
        try db.write { try $0.execute(sql: "UPDATE game SET song_print = ? WHERE id = ?", arguments: [print.text, id]) }
    }

    /// Points the game at `song`, together with every other game that used the same file.
    /// `offsetMs` is how much later every moment comes in it: the levels and their drafts move along.
    public func reassignSong(_ id: String, _ song: SongRef, offsetMs: Int64 = 0) throws -> Reassigned {
        let result = try db.write { db in
            let oldUri = try Self.songUri(db, id)
            if offsetMs != 0 {
                let ids = try String.fetchAll(
                    db, sql: "SELECT id FROM game WHERE id = ? OR song_uri = ?", arguments: [id, oldUri])
                for id in ids { try Self.shift(db, id, byMs: offsetMs) }
            }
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

    /// `chart_rev` stays: it is still the same level, so its records still count.
    private static func shift(_ db: Database, _ id: String, byMs offset: Int64) throws {
        guard let row = try GameRow.fetchOne(db, sql: "SELECT * FROM game WHERE id = ?", arguments: [id]) else { return }
        guard let moved = try row.level().shifted(byMs: offset) else { return }
        let derived = GameDerived.of(moved.chart, rangeStartMs: moved.rangeStartMs, rangeEndMs: moved.rangeEndMs)
        try db.execute(
            sql: """
                UPDATE game SET chart_json = ?, range_start_ms = ?, range_end_ms = ?, song_print = ?, difficulty = ?,
                  tap_count = ?, hold_count = ?, line_count = ?, max_simul = ?, derived_version = ?
                WHERE id = ?
                """,
            arguments: [
                ChartJson.encode(moved.chart), moved.rangeStartMs, moved.rangeEndMs,
                row.songPrint.flatMap(SongPrint.init(text:))?.shifted(byMs: offset).text, derived.difficulty, derived.tap,
                derived.hold, derived.line, derived.maxSimul, Difficulty.formulaVersion, id,
            ])
        guard let draft = try Row.fetchOne(db, sql: "SELECT * FROM edit_draft WHERE game_id = ?", arguments: [id]) else { return }
        let state = (try? ChartJson.decode(draft["chart_json"])).flatMap {
            EditState($0, draft["range_start_ms"], draft["range_end_ms"]).shifted(byMs: offset)
        }
        guard let state else {
            try db.execute(sql: "DELETE FROM edit_draft WHERE game_id = ?", arguments: [id])
            return
        }
        try db.execute(
            sql: "UPDATE edit_draft SET chart_json = ?, range_start_ms = ?, range_end_ms = ? WHERE game_id = ?",
            arguments: [ChartJson.encode(state.chart), state.rangeStartMs, state.rangeEndMs, id])
    }

    private static func songUri(_ db: Database, _ id: String) throws -> String? {
        try String.fetchOne(db, sql: "SELECT song_uri FROM game WHERE id = ?", arguments: [id])
    }

    private static func usage(_ db: Database, _ uri: String) throws -> Int {
        try Int.fetchOne(db, sql: "SELECT COUNT(*) FROM game WHERE song_uri = ?", arguments: [uri]) ?? 0
    }
}
