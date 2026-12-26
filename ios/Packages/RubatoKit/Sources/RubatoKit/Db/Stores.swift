import Foundation
import GRDB
import RubatoCore

public final class BestRecordRepository: Sendable {
    private let db: RubatoDb
    private let games: GameRepository

    public init(_ db: RubatoDb, _ games: GameRepository) {
        self.db = db
        self.games = games
    }

    public func get(_ gameId: String, _ speed: PlaySpeed) throws -> BestRecord? {
        try db.read { try Self.get($0, gameId, speed) }
    }

    /// Whether the game has a record at any speed.
    public func exists(_ gameId: String) throws -> Bool {
        try db.read {
            try Bool.fetchOne($0, sql: "SELECT EXISTS (SELECT 1 FROM best_record WHERE game_id = ?)", arguments: [gameId])
                ?? false
        }
    }

    private static func get(_ db: Database, _ gameId: String, _ speed: PlaySpeed) throws -> BestRecord? {
        try Row.fetchOne(
            db, sql: "SELECT * FROM best_record WHERE game_id = ? AND speed = ?", arguments: [gameId, speed.rawValue]
        ).map(BestRecord.init)
    }

    /// Keeps a finished game and what it changes about the best record of its speed.
    /// Called only when a real game reaches the result screen.
    @discardableResult
    public func record(
        _ gameId: String, _ speed: PlaySpeed, _ summary: ScoreSummary, nowMs: Int64
    ) throws -> BestUpdate? {
        let update: BestUpdate? = try db.write { db in
            guard let chart = try GameRepository.chart(db, gameId) else { return nil }
            let result = BestRecordRule.apply(try Self.get(db, gameId, speed), summary, chartRev: chart.chartRev)
            let best = result.current
            try db.execute(
                sql: """
                    INSERT OR REPLACE INTO best_record(game_id, speed, score, rank, max_combo, score_chart_rev)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """,
                arguments: [
                    gameId, speed.rawValue, best.score, (best.rank ?? summary.rank).code, best.maxCombo,
                    best.scoreChartRev,
                ])
            try db.execute(
                sql: """
                    INSERT INTO play_record
                      (id, game_id, played_at, chart_rev, speed, score, rank, max_combo, perfect, great, good, miss)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                arguments: [
                    UUID().uuidString.lowercased(), gameId, nowMs, chart.chartRev, speed.rawValue, summary.score,
                    summary.rank.code, summary.maxCombo, summary.perfect, summary.great, summary.good, summary.miss,
                ])
            return result
        }
        if update != nil { games.bumpExternal() }
        return update
    }
}

extension BestRecord {
    init(_ row: Row) {
        self.init(
            score: row["score"], rank: Rank(rawValue: row["rank"]), maxCombo: row["max_combo"],
            scoreChartRev: row["score_chart_rev"])
    }
}

/// Every finished game, newest first.
public final class PlayRecordRepository: Sendable {
    private let db: RubatoDb

    public init(_ db: RubatoDb) { self.db = db }

    /// The records of one game, or of all games.
    public func list(_ gameId: String? = nil) throws -> [PlayRecord] {
        try db.read {
            try Row.fetchAll(
                $0,
                sql: """
                    SELECT r.*, g.song_uri, g.song_title, g.song_artist, g.song_file_name, g.song_duration_ms, g.difficulty
                    FROM play_record r JOIN game g ON g.id = r.game_id
                    WHERE ? IS NULL OR r.game_id = ?
                    ORDER BY r.played_at DESC, r.rowid DESC
                    """, arguments: [gameId, gameId]
            ).map(Self.record)
        }
    }

    private static func record(_ row: Row) -> PlayRecord {
        PlayRecord(
            id: row["id"], gameId: row["game_id"], playedAt: row["played_at"],
            speed: PlaySpeed(rawValue: row["speed"]) ?? .normal,
            summary: ScoreSummary(
                score: row["score"], rank: Rank(rawValue: row["rank"]) ?? Rank.of(row["score"]), maxCombo: row["max_combo"],
                perfect: row["perfect"], great: row["great"], good: row["good"], miss: row["miss"]),
            songUri: row["song_uri"],
            label: SongLabel(
                title: row["song_title"], artist: row["song_artist"], fileName: row["song_file_name"],
                durationMs: row["song_duration_ms"]))
    }
}

/// The player's own background picture, a JPEG.
public final class BackgroundStore: Sendable {
    private let db: RubatoDb

    public init(_ db: RubatoDb) { self.db = db }

    public func load() throws -> Data? {
        try db.read { try Data.fetchOne($0, sql: "SELECT jpeg FROM background_image WHERE id = 1") }
    }

    public func save(_ jpeg: Data) throws {
        try db.write {
            try $0.execute(sql: "INSERT OR REPLACE INTO background_image (id, jpeg) VALUES (1, ?)", arguments: [jpeg])
        }
    }

    public func delete() throws { try db.write { try $0.execute(sql: "DELETE FROM background_image") } }
}

public final class DbChartStore: ChartStore {
    private let db: RubatoDb
    private let games: GameRepository

    public init(_ db: RubatoDb, _ games: GameRepository) {
        self.db = db
        self.games = games
    }

    public func load(_ gameId: String) throws -> StoredGame? {
        guard let row = try games.row(gameId) else { return nil }
        return StoredGame(
            gameId: row.id, title: row.songTitle ?? row.songFileName?.droppingExtension(), artist: row.songArtist,
            songUri: row.songUri, songDurationMs: row.songUri == nil ? nil : row.songDurationMs,
            chart: try ChartJson.decode(row.chartJson), rangeStartMs: row.rangeStartMs, rangeEndMs: row.rangeEndMs,
            chartRev: row.chartRev, songTagTitle: row.songTitle)
    }

    /// Saves the chart, bumps `chart_rev`, drops the draft. Returns the new `chart_rev`.
    public func save(_ save: ChartSave) throws -> Int {
        let rev = try db.write { db in
            try db.execute(
                sql: """
                    UPDATE game SET chart_json = ?, range_start_ms = ?, range_end_ms = ?, chart_rev = chart_rev + 1,
                      difficulty = ?, tap_count = ?, hold_count = ?, line_count = ?, max_simul = ?, derived_version = ?
                    WHERE id = ?
                    """,
                arguments: [
                    ChartJson.encode(save.chart), save.rangeStartMs, save.rangeEndMs, save.difficulty,
                    save.counts.tap, save.counts.hold, save.counts.line, min(max(save.maxSimultaneous, 1), 10),
                    Difficulty.formulaVersion, save.gameId,
                ])
            try db.execute(sql: "DELETE FROM edit_draft WHERE game_id = ?", arguments: [save.gameId])
            guard let chart = try GameRepository.chart(db, save.gameId) else { throw GameMissingError(id: save.gameId) }
            return chart.chartRev
        }
        games.bumpExternal()
        return rev
    }
}

public struct GameMissingError: Error, Equatable {
    public let id: String
}

public final class DbEditDraftStore: EditDraftStore {
    private let db: RubatoDb

    public init(_ db: RubatoDb) { self.db = db }

    public func load(_ gameId: String) throws -> EditDraft? {
        let row = try db.read {
            try Row.fetchOne($0, sql: "SELECT * FROM edit_draft WHERE game_id = ?", arguments: [gameId])
        }
        guard let row else { return nil }
        guard let chart = try? ChartJson.decode(row["chart_json"]) else {
            try delete(gameId)
            return nil
        }
        return EditDraft(
            gameId: gameId, baseChartRev: row["base_chart_rev"], rangeStartMs: row["range_start_ms"],
            rangeEndMs: row["range_end_ms"], chart: chart, savedAtMs: row["saved_at"])
    }

    public func save(_ draft: EditDraft) throws {
        try db.write {
            try $0.execute(
                sql: """
                    INSERT OR REPLACE INTO edit_draft
                      (game_id, base_chart_rev, range_start_ms, range_end_ms, chart_json, saved_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """,
                arguments: [
                    draft.gameId, draft.baseChartRev, draft.rangeStartMs, draft.rangeEndMs,
                    ChartJson.encode(draft.chart), draft.savedAtMs,
                ])
        }
    }

    public func delete(_ gameId: String) throws {
        try db.write { try $0.execute(sql: "DELETE FROM edit_draft WHERE game_id = ?", arguments: [gameId]) }
    }
}

public final class DbGameSettingsStore: GameSettingsStore {
    private let db: RubatoDb

    public init(_ db: RubatoDb) { self.db = db }

    public func load() -> GameSettings {
        let row = try? db.read { try Row.fetchOne($0, sql: "SELECT * FROM settings WHERE id = 1") }
        guard let row else { return GameSettings() }
        return GameSettings(
            language: AppLanguage.fromCode(row["language"]), themeId: row["theme_id"], hitSound: row["hit_sound"],
            hitSoundBluetooth: row["hit_sound_bluetooth"], uiSound: row["ui_sound"],
            speed: PlaySpeed(rawValue: row["speed"]) ?? .normal, haptic: row["haptic"],
            background: BackgroundSettings(
                on: row["background_on"], dim: row["background_dim"], blur: row["background_blur"]))
    }

    public func save(_ settings: GameSettings) throws {
        try db.write {
            try $0.execute(
                sql: """
                    UPDATE settings SET language = ?, theme_id = ?, hit_sound = ?, hit_sound_bluetooth = ?, ui_sound = ?,
                      speed = ?, haptic = ?, background_on = ?, background_dim = ?, background_blur = ?
                    WHERE id = 1
                    """,
                arguments: [
                    settings.language.code, settings.themeId, settings.hitSound, settings.hitSoundBluetooth,
                    settings.uiSound, settings.speed.rawValue, settings.haptic, settings.background.on,
                    settings.background.dim, settings.background.blur,
                ])
        }
    }
}
