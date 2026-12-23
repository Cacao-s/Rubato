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

    public func get(_ gameId: String) throws -> BestRecord? { try db.read { try Self.get($0, gameId) } }

    private static func get(_ db: Database, _ gameId: String) throws -> BestRecord? {
        try Row.fetchOne(db, sql: "SELECT * FROM best_record WHERE game_id = ?", arguments: [gameId]).map {
            BestRecord(
                score: $0["score"], rank: Rank(rawValue: $0["rank"]), maxCombo: $0["max_combo"],
                scoreChartRev: $0["score_chart_rev"])
        }
    }

    /// Called only when a real game reaches the result screen.
    @discardableResult
    public func record(_ gameId: String, _ summary: ScoreSummary) throws -> BestUpdate? {
        let update: BestUpdate? = try db.write { db in
            guard let chart = try GameRepository.chart(db, gameId) else { return nil }
            let result = BestRecordRule.apply(try Self.get(db, gameId), summary, chartRev: chart.chartRev)
            let best = result.current
            try db.execute(
                sql: """
                    INSERT OR REPLACE INTO best_record(game_id, score, rank, max_combo, score_chart_rev)
                    VALUES (?, ?, ?, ?, ?)
                    """,
                arguments: [gameId, best.score, (best.rank ?? summary.rank).code, best.maxCombo, best.scoreChartRev])
            return result
        }
        if update != nil { games.bumpExternal() }
        return update
    }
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
            hitSoundBluetooth: row["hit_sound_bluetooth"], uiSound: row["ui_sound"])
    }

    public func save(_ settings: GameSettings) throws {
        try db.write {
            try $0.execute(
                sql: """
                    UPDATE settings SET language = ?, theme_id = ?, hit_sound = ?, hit_sound_bluetooth = ?, ui_sound = ?
                    WHERE id = 1
                    """,
                arguments: [
                    settings.language.code, settings.themeId, settings.hitSound, settings.hitSoundBluetooth,
                    settings.uiSound,
                ])
        }
    }
}
