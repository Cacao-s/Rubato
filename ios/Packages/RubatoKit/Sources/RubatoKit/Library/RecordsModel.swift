import Combine
import RubatoCore

/// S18: the finished games, of one level or of every song.
@MainActor
public final class RecordsModel: ObservableObject {
    public enum Scope: Sendable {
        case game
        case all
    }

    /// The level S18 was opened for.
    public let game: GameListItem
    @Published public var scope = Scope.game
    @Published public private(set) var failed = false
    @Published private var all: [PlayRecord]?

    private let store: PlayRecordRepository

    init(game: GameListItem, store: PlayRecordRepository) {
        self.game = game
        self.store = store
    }

    /// Newest first; nil while they are read.
    public var shown: [PlayRecord]? {
        scope == .all ? all : all?.filter { $0.gameId == game.id }
    }

    public func load() async {
        do {
            all = try await offMain { [store] in try store.list() }
            failed = false
        } catch {
            failed = true
        }
    }
}
