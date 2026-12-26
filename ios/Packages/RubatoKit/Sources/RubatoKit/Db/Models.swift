import Foundation
import RubatoCore

/// Values of `game.song_source`.
public enum SongKind {
    /// A song of the music library (`ipod-library:<persistentID>`).
    public static let mediaStore = "media_store"
    /// A file copied into the app (`songs/<uuid>.<ext>`).
    public static let document = "document"
    /// A song shipped with the app.
    public static let asset = "asset"
}

public struct SongRef: Equatable, Sendable {
    public var uri: String
    public var source: String
    public var title: String?
    public var artist: String?
    public var fileName: String?
    public var durationMs: Int64

    public init(uri: String, source: String, title: String?, artist: String?, fileName: String?, durationMs: Int64) {
        self.uri = uri
        self.source = source
        self.title = title
        self.artist = artist
        self.fileName = fileName
        self.durationMs = durationMs
    }
}

public struct SongLabel: Equatable, Sendable {
    public var title: String?
    public var artist: String?
    public var fileName: String?
    public var durationMs: Int64

    public init(title: String?, artist: String?, fileName: String?, durationMs: Int64) {
        self.title = title
        self.artist = artist
        self.fileName = fileName
        self.durationMs = durationMs
    }

    @MainActor public func displayTitle() -> String {
        title ?? fileName?.droppingExtension() ?? StringKey.common_untitled.text()
    }
}

public struct BestRecord: Equatable, Sendable {
    public var score: Int64
    public var rank: Rank?
    public var maxCombo: Int
    public var scoreChartRev: Int

    public init(score: Int64, rank: Rank?, maxCombo: Int, scoreChartRev: Int) {
        self.score = score
        self.rank = rank
        self.maxCombo = maxCombo
        self.scoreChartRev = scoreChartRev
    }
}

/// A row of S1. It never carries the chart.
public struct GameListItem: Equatable, Identifiable, Sendable {
    public var id: String
    public var song: SongRef?
    public var rangeStartMs: Int64
    public var rangeEndMs: Int64
    public var chartRev: Int
    public var difficulty: Int
    public var tapCount: Int
    public var holdCount: Int
    public var lineCount: Int
    public var maxSimul: Int
    public var createdAt: Int64
    public var lastPlayedAt: Int64?
    /// The best record of every speed the game was finished at.
    public var bests: [PlaySpeed: BestRecord]
    /// The speed chosen for this game alone; nil follows the settings.
    public var ownSpeed: PlaySpeed?
    /// The speed the game is played at.
    public var speed: PlaySpeed
    public var label: SongLabel

    public init(
        id: String, song: SongRef?, rangeStartMs: Int64, rangeEndMs: Int64, chartRev: Int, difficulty: Int,
        tapCount: Int, holdCount: Int, lineCount: Int, maxSimul: Int, createdAt: Int64, lastPlayedAt: Int64?,
        bests: [PlaySpeed: BestRecord] = [:], ownSpeed: PlaySpeed? = nil, defaultSpeed: PlaySpeed = .normal,
        label: SongLabel? = nil
    ) {
        self.id = id
        self.song = song
        self.rangeStartMs = rangeStartMs
        self.rangeEndMs = rangeEndMs
        self.chartRev = chartRev
        self.difficulty = difficulty
        self.tapCount = tapCount
        self.holdCount = holdCount
        self.lineCount = lineCount
        self.maxSimul = maxSimul
        self.createdAt = createdAt
        self.lastPlayedAt = lastPlayedAt
        self.bests = bests
        self.ownSpeed = ownSpeed
        speed = ownSpeed ?? defaultSpeed
        self.label =
            label
            ?? SongLabel(
                title: song?.title, artist: song?.artist, fileName: song?.fileName,
                durationMs: song?.durationMs ?? rangeEndMs)
    }

    public var title: String? { label.title ?? label.fileName?.droppingExtension() }
    public var artist: String? { label.artist }
    /// The best record at the speed the game is played at.
    public var best: BestRecord? { bests[speed] }
    public var chartChanged: Bool {
        best.map { ChartChanged.isChanged(scoreChartRev: $0.scoreChartRev, gameChartRev: chartRev) } ?? false
    }
    public var isDemo: Bool { song?.uri == DemoSongRef.uri }
    public var playedAt: Int64 { lastPlayedAt ?? createdAt }

    @MainActor public func displayTitle() -> String { title ?? StringKey.common_untitled.text() }
}

public struct PlayRecord: Equatable, Identifiable, Sendable {
    public let id: String
    public let gameId: String
    public let playedAt: Int64
    public let speed: PlaySpeed
    public let summary: ScoreSummary
    public let songUri: String?
    public let label: SongLabel

    public init(
        id: String, gameId: String, playedAt: Int64, speed: PlaySpeed, summary: ScoreSummary, songUri: String?,
        label: SongLabel
    ) {
        self.id = id
        self.gameId = gameId
        self.playedAt = playedAt
        self.speed = speed
        self.summary = summary
        self.songUri = songUri
        self.label = label
    }
}

public struct StoredChart: Equatable, Sendable {
    public let chartJson: String
    public let chartRev: Int
}

public enum DemoSongRef {
    public static let uri = "asset:demo/demo-song.mp3"
}

public enum ListSort: String, CaseIterable, Sendable {
    case played
    case created
    case title
    case difficulty

    public var code: String { rawValue }

    public var label: StringKey {
        switch self {
        case .played: .s1_sort_recent
        case .created: .s1_sort_created
        case .title: .s1_sort_title
        case .difficulty: .s1_sort_difficulty
        }
    }

    public static func fromCode(_ code: String?) -> ListSort { code.flatMap(ListSort.init(rawValue:)) ?? .played }
}

extension [GameListItem] {
    public func sorted(by sort: ListSort) -> [GameListItem] {
        switch sort {
        case .played: stableSorted { -$0.playedAt }
        case .created: stableSorted { -$0.createdAt }
        case .title: stableSorted { ($0.title ?? "").uppercased().lowercased() }
        case .difficulty: stableSorted { -$0.difficulty }
        }
    }
}

public enum BestOutcome: Sendable {
    case first
    case newRecord
    case refreshed
    case unchanged
}

public struct BestUpdate: Equatable, Sendable {
    public let outcome: BestOutcome
    public let previous: BestRecord?
    public let current: BestRecord
    public let chartChanged: Bool
}

public enum BestRecordRule {
    public static func apply(_ existing: BestRecord?, _ summary: ScoreSummary, chartRev: Int) -> BestUpdate {
        guard let existing else {
            let record = BestRecord(
                score: summary.score, rank: summary.rank, maxCombo: summary.maxCombo, scoreChartRev: chartRev)
            return BestUpdate(outcome: .first, previous: nil, current: record, chartChanged: false)
        }
        let changed = ChartChanged.isChanged(scoreChartRev: existing.scoreChartRev, gameChartRev: chartRev)
        var current = existing
        current.maxCombo = max(existing.maxCombo, summary.maxCombo)
        if summary.score > existing.score {
            current.score = summary.score
            current.rank = summary.rank
            current.scoreChartRev = chartRev
            return BestUpdate(outcome: .newRecord, previous: existing, current: current, chartChanged: false)
        }
        if summary.score == existing.score && changed {
            current.scoreChartRev = chartRev
            return BestUpdate(outcome: .refreshed, previous: existing, current: current, chartChanged: false)
        }
        return BestUpdate(outcome: .unchanged, previous: existing, current: current, chartChanged: changed)
    }
}

public enum ChartChanged {
    public static func isChanged(scoreChartRev: Int, gameChartRev: Int) -> Bool { scoreChartRev != gameChartRev }
}

/// The columns of `game` derived from the enabled notes inside the range.
public struct GameDerived: Equatable, Sendable {
    public let difficulty: Int
    public let tap: Int
    public let hold: Int
    public let line: Int
    public let maxSimul: Int

    public static func of(_ chart: Chart, rangeStartMs: Int64, rangeEndMs: Int64) -> GameDerived {
        let notes = chart.playableNotes(rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs)
        let counts = ChartStats.counts(notes)
        return GameDerived(
            difficulty: Difficulty.of(notes, rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs),
            tap: counts.tap, hold: counts.hold, line: counts.line,
            maxSimul: min(max(ChartStats.maxSimultaneous(notes), 1), 10))
    }
}
