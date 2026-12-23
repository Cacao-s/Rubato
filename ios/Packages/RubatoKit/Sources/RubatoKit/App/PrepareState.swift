import Combine
import RubatoCore

/// S14: loading one game, what to warn about, and what the player already answered.
@MainActor
public final class PrepareState: ObservableObject {
    public let game: GameListItem
    @Published public internal(set) var progress: Float = 0
    @Published public internal(set) var loaded = false
    @Published public internal(set) var alerts: [PrepareAlert] = []
    @Published public internal(set) var callNotice = false
    @Published public internal(set) var output: OutputDevice?
    @Published public internal(set) var offsetMs = 0
    @Published public internal(set) var bestRec: BestRecord?
    @Published public internal(set) var hasMusic = false

    public internal(set) var chart: Chart?
    var chartRev: Int
    var pcm: DecodedPcm?
    var answers = PrepareAnswers()
    var job: Task<Void, Never>?

    init(game: GameListItem) {
        self.game = game
        bestRec = game.best
        chartRev = game.chartRev
    }
}
