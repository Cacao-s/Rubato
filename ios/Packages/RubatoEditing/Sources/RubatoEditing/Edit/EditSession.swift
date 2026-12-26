import RubatoCore

public final class EditState {
    public let chart: Chart
    public let rangeStartMs: Int64
    public let rangeEndMs: Int64

    public init(_ chart: Chart, _ rangeStartMs: Int64, _ rangeEndMs: Int64) {
        self.chart = chart
        self.rangeStartMs = rangeStartMs
        self.rangeEndMs = rangeEndMs
    }

    public private(set) lazy var playable: [Note] = chart.playableNotes(
        rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs)

    public private(set) lazy var difficulty: Int = Difficulty.of(
        playable, rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs)

    public private(set) lazy var autoCount: Int = playable.count { $0.source == .auto }
    public private(set) lazy var manualCount: Int = playable.count { $0.source == .manual }
    public private(set) lazy var counts: NoteCounts = ChartStats.counts(playable)

    public func copy(chart: Chart? = nil, rangeStartMs: Int64? = nil, rangeEndMs: Int64? = nil) -> EditState {
        EditState(chart ?? self.chart, rangeStartMs ?? self.rangeStartMs, rangeEndMs ?? self.rangeEndMs)
    }

    /// The same level for a copy of the song in which every moment comes `offset` later.
    /// Nil when too little of it would be left.
    public func shifted(byMs offset: Int64) -> EditState? {
        let start = max(rangeStartMs + offset, 0)
        let end = rangeEndMs + offset
        guard RangeRules.validate(start, end) == nil else { return nil }
        let next = EditState(chart.shifted(byMs: offset), start, end)
        return next.playable.isEmpty ? nil : next
    }
}

public final class EditSession {
    public static let historyLimit = 100
    private static let neverSaved: Int64 = -1

    private struct Step {
        let state: EditState
        let id: Int64
    }

    public let maxSteps: Int
    public let openedDifficulty: Int

    private var undoStack: [Step] = []
    private var redoStack: [Step] = []
    private var nextId: Int64 = 1
    private var current: Step
    private var savedId: Int64

    public init(
        _ initial: EditState, startDirty: Bool = false, baseDifficulty: Int? = nil,
        maxSteps: Int = EditSession.historyLimit
    ) {
        self.maxSteps = maxSteps
        current = Step(state: initial, id: 0)
        savedId = startDirty ? Self.neverSaved : 0
        openedDifficulty = baseDifficulty ?? initial.difficulty
    }

    public var state: EditState { current.state }
    public var canUndo: Bool { !undoStack.isEmpty }
    public var canRedo: Bool { !redoStack.isEmpty }
    public var isDirty: Bool { current.id != savedId }

    public var canSave: Bool { !state.playable.isEmpty }

    public var difficultyDelta: Int { state.difficulty - openedDifficulty }

    public func commit(_ next: EditState) {
        undoStack.append(current)
        while undoStack.count > maxSteps { undoStack.removeFirst() }
        redoStack.removeAll()
        current = Step(state: next, id: nextId)
        nextId += 1
    }

    @discardableResult
    public func undo() -> Bool {
        guard let previous = undoStack.popLast() else { return false }
        redoStack.append(current)
        current = previous
        return true
    }

    @discardableResult
    public func redo() -> Bool {
        guard let next = redoStack.popLast() else { return false }
        undoStack.append(current)
        current = next
        return true
    }

    /// Moves every step of the history along with the song. A step that cannot move stays where it is.
    public func shift(byMs offset: Int64) {
        func moved(_ step: Step) -> Step { Step(state: step.state.shifted(byMs: offset) ?? step.state, id: step.id) }
        undoStack = undoStack.map(moved)
        redoStack = redoStack.map(moved)
        current = moved(current)
    }

    public func markSaved() {
        savedId = current.id
    }
}
