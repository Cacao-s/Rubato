public struct Chart: Equatable, Sendable {
    public var geometryVersion: Int
    public var timing: Timing
    public var sweep: Sweep
    public var density: Density
    public var analyzed: [AnalyzedSpan]
    public var notes: [Note]

    public init(
        geometryVersion: Int, timing: Timing, sweep: Sweep, density: Density,
        analyzed: [AnalyzedSpan], notes: [Note]
    ) {
        self.geometryVersion = geometryVersion
        self.timing = timing
        self.sweep = sweep
        self.density = density
        self.analyzed = analyzed
        self.notes = notes
    }

    public func playableNotes(rangeStartMs: Int64, rangeEndMs: Int64) -> [Note] {
        notes.filter { $0.enabled && $0.t >= rangeStartMs && $0.t < rangeEndMs }
    }
}

public struct Timing: Equatable, Sendable {
    public var bpm: Double
    public var variable: Bool
    public var beats: [Int64]
    public var bars: [Int]

    public init(bpm: Double, variable: Bool, beats: [Int64], bars: [Int]) {
        self.bpm = bpm
        self.variable = variable
        self.beats = beats
        self.bars = bars
    }
}

public struct Sweep: Equatable, Sendable {
    public var periodMs: Int64
    public var originMs: Int64
    public var yTop: Double
    public var yBot: Double
    public var firstDir: SweepDirection

    public init(periodMs: Int64, originMs: Int64, yTop: Double, yBot: Double, firstDir: SweepDirection) {
        self.periodMs = periodMs
        self.originMs = originMs
        self.yTop = yTop
        self.yBot = yBot
        self.firstDir = firstDir
    }
}

public enum SweepDirection: String, CaseIterable, Sendable {
    case down
    case up

    public var opposite: SweepDirection { self == .down ? .up : .down }
}

public struct Density: Equatable, Sendable {
    public var value: Double
    public var base: Int

    public init(value: Double, base: Int) {
        self.value = value
        self.base = base
    }
}

public struct AnalyzedSpan: Equatable, Sendable {
    public var startMs: Int64
    public var endMs: Int64
    public var gen: String
    public var cfg: Int

    public init(startMs: Int64, endMs: Int64, gen: String, cfg: Int) {
        self.startMs = startMs
        self.endMs = endMs
        self.gen = gen
        self.cfg = cfg
    }
}

public enum NoteKind: String, CaseIterable, Sendable {
    case tap
    case hold
    case line
}

public enum NoteSource: String, CaseIterable, Sendable {
    case auto
    case manual
}

public enum Note: Equatable, Sendable {
    case tap(TapNote)
    case hold(HoldNote)
    case line(LineNote)

    public var t: Int64 {
        switch self {
        case .tap(let n): n.t
        case .hold(let n): n.t
        case .line(let n): n.t
        }
    }

    public var x: Double {
        switch self {
        case .tap(let n): n.x
        case .hold(let n): n.x
        case .line(let n): n.x
        }
    }

    public var source: NoteSource {
        switch self {
        case .tap(let n): n.source
        case .hold(let n): n.source
        case .line(let n): n.source
        }
    }

    public var importance: Double? {
        switch self {
        case .tap(let n): n.importance
        case .hold(let n): n.importance
        case .line(let n): n.importance
        }
    }

    public var enabled: Bool {
        switch self {
        case .tap(let n): n.enabled
        case .hold(let n): n.enabled
        case .line(let n): n.enabled
        }
    }

    public var kind: NoteKind {
        switch self {
        case .tap: .tap
        case .hold: .hold
        case .line: .line
        }
    }

    public var endMs: Int64 {
        switch self {
        case .tap(let n): n.t
        case .hold(let n): n.t + n.durationMs
        case .line(let n): n.points.last?.t ?? n.t
        }
    }

    public var unitCount: Int {
        switch self {
        case .tap, .hold: 1
        case .line(let n): 1 + n.points.count
        }
    }
}

public struct TapNote: Equatable, Sendable {
    public var t: Int64
    public var x: Double
    public var source: NoteSource
    public var importance: Double?
    public var enabled: Bool

    public init(t: Int64, x: Double, source: NoteSource = .auto, importance: Double? = nil, enabled: Bool = true) {
        self.t = t
        self.x = x
        self.source = source
        self.importance = importance
        self.enabled = enabled
    }
}

public struct HoldNote: Equatable, Sendable {
    public var t: Int64
    public var x: Double
    public var durationMs: Int64
    public var source: NoteSource
    public var importance: Double?
    public var enabled: Bool

    public init(
        t: Int64, x: Double, durationMs: Int64, source: NoteSource = .auto,
        importance: Double? = nil, enabled: Bool = true
    ) {
        self.t = t
        self.x = x
        self.durationMs = durationMs
        self.source = source
        self.importance = importance
        self.enabled = enabled
    }
}

public struct LineNote: Equatable, Sendable {
    public var t: Int64
    public var x: Double
    public var points: [LinePoint]
    public var source: NoteSource
    public var importance: Double?
    public var enabled: Bool

    public init(
        t: Int64, x: Double, points: [LinePoint], source: NoteSource = .auto,
        importance: Double? = nil, enabled: Bool = true
    ) {
        self.t = t
        self.x = x
        self.points = points
        self.source = source
        self.importance = importance
        self.enabled = enabled
    }
}

public struct LinePoint: Equatable, Sendable {
    public var t: Int64
    public var x: Double

    public init(t: Int64, x: Double) {
        self.t = t
        self.x = x
    }
}

extension [Note] {
    public func unitCount() -> Int { reduce(0) { $0 + $1.unitCount } }
}
