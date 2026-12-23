import RubatoCore
import RubatoGenerator

public enum AddResult {
    case added(state: EditState, note: Note, exceedsFingers: Bool)
    case rejected(reason: AddRejection, note: Note, blockers: [Note])
}

public enum AddRejection: CaseIterable, Sendable {
    case duplicate
    case outOfRange
    case coveredByLong
    case coversOthers
    case tooClose
    case tooManySimultaneous
    case flatLine

    public static func of(_ problem: PlacementProblem) -> AddRejection {
        switch problem {
        case .coveredByLong: .coveredByLong
        case .coversOthers: .coversOthers
        case .tooClose: .tooClose
        case .tooManySimultaneous: .tooManySimultaneous
        case .outOfBounds: .tooClose
        case .lineTooFlat: .flatLine
        }
    }
}

public struct DensityResult {
    public let state: EditState
    public let maxedOut: Bool

    public init(state: EditState, maxedOut: Bool) {
        self.state = state
        self.maxedOut = maxedOut
    }
}

public enum ChartEditing {
    public static let maxSimultaneous = ChartStats.maxSimultaneousManual

    private static let duplicateMs: Int64 = 50
    private static let duplicateDistance = Geometry.noteRadius * 0.8
    private static let reachMs: Int64 = 100

    public static func clampX(_ x: Double) -> Double { NotePlacement.clampX(x) }

    public static func manualTap(_ t: Int64, _ x: Double) -> TapNote {
        TapNote(t: t, x: clampX(x), source: .manual)
    }

    public static func manualHold(_ t: Int64, _ x: Double, _ durationMs: Int64) -> HoldNote {
        HoldNote(t: t, x: clampX(x), durationMs: durationMs, source: .manual)
    }

    public static func manualLine(_ t: Int64, _ x: Double, _ points: [LinePoint]) -> LineNote {
        LineNote(
            t: t, x: clampX(x), points: points.map { LinePoint(t: $0.t, x: clampX($0.x)) }, source: .manual)
    }

    public static func add(_ state: EditState, _ requested: Note, maxFingers: Int? = nil) -> AddResult {
        let placement = NotePlacement(state.chart.sweep)
        let note = placement.clearOfPause(requested)
        if note.t < state.rangeStartMs || note.t >= state.rangeEndMs {
            return .rejected(reason: .outOfRange, note: note, blockers: [])
        }
        if let duplicate = findDuplicate(state, note) {
            return .rejected(reason: .duplicate, note: note, blockers: [duplicate])
        }
        let check = placement.check(note, state.playable, maxSimultaneous: maxSimultaneous)
        if let problem = check.problem {
            return .rejected(reason: AddRejection.of(problem), note: note, blockers: check.blockers)
        }
        var chart = state.chart
        chart.notes = (chart.notes + [note]).sortedInNoteOrder()
        let next = state.copy(chart: chart)
        var exceeds = false
        if let maxFingers {
            let near = { (n: Note) in n.endMs >= note.t - reachMs && n.t <= note.endMs + reachMs }
            exceeds =
                ChartStats.maxSimultaneous(next.playable.filter(near)) > maxFingers
                && ChartStats.maxSimultaneous(state.playable.filter(near)) <= maxFingers
        }
        return .added(state: next, note: note, exceedsFingers: exceeds)
    }

    private static func findDuplicate(_ state: EditState, _ note: Note) -> Note? {
        let sweep = state.chart.sweep
        let y = sweep.yAt(note.t)
        return state.playable.first {
            abs($0.t - note.t) <= duplicateMs
                && Geometry.distance($0.x, sweep.yAt($0.t), note.x, y) < duplicateDistance
        }
    }

    public static func remove(_ state: EditState, _ note: Note) -> EditState {
        var chart = state.chart
        guard let index = chart.notes.firstIndex(of: note) else { return state }
        chart.notes.remove(at: index)
        let base =
            note.source == .auto && note.enabled ? max(0, chart.density.base - 1) : chart.density.base
        chart.density = Density(value: chart.density.value, base: base)
        return state.copy(chart: chart)
    }

    public static func applyDensity(_ state: EditState, _ value: Double) -> DensityResult {
        let adjusted = state.copy(chart: DensityAdjuster.apply(state.chart, value: value))
        let raised = adjusted.chart.density.value > state.chart.density.value
        return DensityResult(state: adjusted, maxedOut: raised && adjusted.autoCount <= state.autoCount)
    }

    public static func withRange(_ state: EditState, startMs: Int64, endMs: Int64) -> EditState {
        state.copy(rangeStartMs: startMs, rangeEndMs: endMs)
    }
}
