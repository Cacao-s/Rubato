import RubatoCore

public struct StoredGame: Sendable {
    public var gameId: String
    public var title: String?
    public var artist: String?
    public var songUri: String?
    public var songDurationMs: Int64?
    public var chart: Chart
    public var rangeStartMs: Int64
    public var rangeEndMs: Int64
    public var chartRev: Int
    public var songTagTitle: String?

    public init(
        gameId: String, title: String?, artist: String?, songUri: String?, songDurationMs: Int64?, chart: Chart,
        rangeStartMs: Int64, rangeEndMs: Int64, chartRev: Int, songTagTitle: String? = nil
    ) {
        self.gameId = gameId
        self.title = title
        self.artist = artist
        self.songUri = songUri
        self.songDurationMs = songDurationMs
        self.chart = chart
        self.rangeStartMs = rangeStartMs
        self.rangeEndMs = rangeEndMs
        self.chartRev = chartRev
        self.songTagTitle = songTagTitle
    }
}

public struct ChartSave: Sendable {
    public let gameId: String
    public let chart: Chart
    public let rangeStartMs: Int64
    public let rangeEndMs: Int64
    public let difficulty: Int
    public let counts: NoteCounts
    public let maxSimultaneous: Int

    public init(
        gameId: String, chart: Chart, rangeStartMs: Int64, rangeEndMs: Int64, difficulty: Int, counts: NoteCounts,
        maxSimultaneous: Int
    ) {
        self.gameId = gameId
        self.chart = chart
        self.rangeStartMs = rangeStartMs
        self.rangeEndMs = rangeEndMs
        self.difficulty = difficulty
        self.counts = counts
        self.maxSimultaneous = maxSimultaneous
    }
}

public protocol ChartStore: Sendable {
    func load(_ gameId: String) throws -> StoredGame?
    func save(_ save: ChartSave) throws -> Int
}

public struct EditDraft: Sendable {
    public let gameId: String
    public let baseChartRev: Int
    public let rangeStartMs: Int64
    public let rangeEndMs: Int64
    public let chart: Chart
    public let savedAtMs: Int64

    public init(
        gameId: String, baseChartRev: Int, rangeStartMs: Int64, rangeEndMs: Int64, chart: Chart, savedAtMs: Int64
    ) {
        self.gameId = gameId
        self.baseChartRev = baseChartRev
        self.rangeStartMs = rangeStartMs
        self.rangeEndMs = rangeEndMs
        self.chart = chart
        self.savedAtMs = savedAtMs
    }
}

public protocol EditDraftStore: Sendable {
    func load(_ gameId: String) throws -> EditDraft?
    func save(_ draft: EditDraft) throws
    func delete(_ gameId: String) throws
}
