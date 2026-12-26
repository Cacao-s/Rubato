import Foundation
import RubatoCore

struct NoteSpec {
    let t: Int64
    let kind: NoteKind
    let importance: Double
    let durationMs: Int64
    let pointTimes: [Int64]
    let lineShapes: [[Double]]
    let targetX: [Double]?
    let pitch: Int?
    let lastPitch: Int?

    init(
        _ t: Int64, _ kind: NoteKind, _ importance: Double, durationMs: Int64 = 0, pointTimes: [Int64] = [],
        lineShapes: [[Double]] = [], targetX: [Double]? = nil, pitch: Int? = nil, lastPitch: Int? = nil
    ) {
        self.t = t
        self.kind = kind
        self.importance = importance
        self.durationMs = durationMs
        self.pointTimes = pointTimes
        self.lineShapes = lineShapes
        self.targetX = targetX
        self.pitch = pitch
        self.lastPitch = lastPitch ?? pitch
    }

    var variants: Int { kind == .line ? lineShapes.count : 1 }

    func build(_ x: Double, variant: Int = 0, enabled: Bool = true) -> Note {
        switch kind {
        case .tap:
            return .tap(TapNote(t: t, x: x, source: .auto, importance: importance, enabled: enabled))
        case .hold:
            return .hold(
                HoldNote(t: t, x: x, durationMs: durationMs, source: .auto, importance: importance, enabled: enabled))
        case .line:
            let offsets = lineShapes[variant]
            let points = pointTimes.enumerated().map { LinePoint(t: $1, x: round3(x + offsets[$0])) }
            return .line(LineNote(t: t, x: x, points: points, source: .auto, importance: importance, enabled: enabled))
        }
    }

    static func of(_ note: Note) -> NoteSpec {
        switch note {
        case .tap(let n): NoteSpec(n.t, .tap, n.importance ?? 0)
        case .hold(let n): NoteSpec(n.t, .hold, n.importance ?? 0, durationMs: n.durationMs)
        case .line(let n):
            NoteSpec(
                n.t, .line, n.importance ?? 0, pointTimes: n.points.map(\.t), lineShapes: [n.points.map { $0.x - n.x }])
        }
    }
}

struct Placer {
    private struct Placed {
        let id: Int
        let shape: Shape
        let lastPitch: Int?
        let lastX: Double

        var note: Note { shape.note }
    }

    private static let scoreEps = 1e-9
    private static let minGapSec = 0.05

    private let rules: NotePlacement
    private let config: PlacementConfig
    private let limit: Int
    private let leadMs: Double
    private let xs: [Double]
    private var placed: [Placed] = []
    private var longestMs = 0.0
    private var nextId = 0

    init(_ rules: NotePlacement, _ config: PlacementConfig, limit: Int = ChartStats.maxSimultaneousAuto) {
        self.rules = rules
        self.config = config
        self.limit = limit
        leadMs = rules.tPre.passes * rules.sweep.passMs
        xs = Self.candidateXs(config.xStep)
    }

    var notes: [Note] { placed.map(\.note) }

    @discardableResult
    mutating func add(_ note: Note, lastPitch: Int? = nil) -> Int {
        var lastX = note.x
        if case .line(let line) = note, let point = line.points.last { lastX = point.x }
        var index = placed.count
        while index > 0 && placed[index - 1].note.t > note.t { index -= 1 }
        let id = nextId
        nextId += 1
        placed.insert(Placed(id: id, shape: rules.shapeOf(note), lastPitch: lastPitch, lastX: lastX), at: index)
        longestMs = max(longestMs, Double(note.endMs - note.t))
        return id
    }

    mutating func remove(_ id: Int) {
        if let index = placed.firstIndex(where: { $0.id == id }) { placed.remove(at: index) }
    }

    func check(_ note: Note) -> PlacementProblem? {
        if !rules.inBounds(note) { return .outOfBounds }
        if rules.isTooFlat(note) { return .lineTooFlat }
        let shape = rules.shapeOf(note)
        let near = nearby(shape.from, shape.to)
        if rules.simultaneousBlockers(note, near.map(\.note), limit: limit) != nil { return .tooManySimultaneous }
        for other in near {
            if let problem = rules.conflict(shape, other.shape) { return problem }
        }
        return nil
    }

    func crowded(_ spec: NoteSpec) -> Bool {
        let probe = spec.build(0.5)
        let shape = rules.shapeOf(probe)
        return rules.simultaneousBlockers(probe, nearby(shape.from, shape.to).map(\.note), limit: limit) != nil
    }

    func best(_ spec: NoteSpec, requireFit: Bool = true) -> Note? {
        if requireFit && crowded(spec) { return nil }
        let prev = previousOf(spec.t)
        let partners = partnersOf(spec.t)
        var best: Note?
        var bestScore = -Double.infinity
        for x in xs {
            for variant in 0..<spec.variants {
                let note = spec.build(x, variant: variant)
                if !rules.inBounds(note) { continue }
                if requireFit && check(note) != nil { continue }
                let score = score(note, spec, prev, partners) - config.overlapWeight * softOverlap(note)
                if score > bestScore + Self.scoreEps {
                    best = note
                    bestScore = score
                }
            }
        }
        return best
    }

    /// Adds a finished note where it is, or as little to the side as its neighbours allow.
    mutating func settle(_ note: Note) -> Note {
        let shape = rules.shapeOf(note)
        let near = nearby(shape.from, shape.to).map(\.shape)
        var best: (note: Note, clashes: Int)?
        for x in [note.x] + xs.stableSorted(by: { abs($0 - note.x) }) {
            let moved = note.movedTo(x)
            if !rules.inBounds(moved) { continue }
            let shape = rules.shapeOf(moved)
            let clashes = near.filter { rules.conflict(shape, $0) != nil }.count
            if clashes < best?.clashes ?? Int.max { best = (moved, clashes) }
            if clashes == 0 { break }
        }
        let settled = best?.note ?? rules.clearOfPause(note)
        add(settled)
        return settled
    }

    mutating func bestPair(_ a: NoteSpec, _ b: NoteSpec) -> (Note, Note)? {
        if crowded(a) { return nil }
        let prev = previousOf(a.t)
        var best: (Note, Note)?
        var bestScore = -Double.infinity
        for x in xs {
            if x >= 0.5 { break }
            let left = a.build(x)
            if check(left) != nil { continue }
            let id = add(left)
            let right = b.build(round3(1.0 - x))
            let fits = check(right) == nil
            let score =
                fits
                ? score(left, a, prev, []) + score(right, b, prev, partnersOf(b.t))
                    - config.overlapWeight * (softOverlap(left) + softOverlap(right))
                : 0.0
            remove(id)
            if fits && score > bestScore + Self.scoreEps {
                best = (left, right)
                bestScore = score
            }
        }
        return best
    }

    private func score(_ note: Note, _ spec: NoteSpec, _ prev: Placed?, _ partners: [Placed]) -> Double {
        let x = note.x
        var score = -config.centerWeight * abs(x - 0.5)
        score -= config.clusterWeight * crowding(x, note.t)
        if let prev, prev.note.endMs <= note.t {
            let prevX = prev.lastX
            let gapMs = note.t - prev.note.endMs
            score -= config.moveWeight * abs(x - prevX)
            let speed = abs(x - prevX) / max(Double(gapMs) / 1000.0, Self.minGapSec)
            if speed > config.comfortSpeed { score -= config.comfortWeight * (speed - config.comfortSpeed) }
            if gapMs < config.alternateMs && (x - 0.5) * (prevX - 0.5) < 0 { score += config.alternateWeight }
            let samePitch = spec.pitch != nil && spec.pitch == prev.lastPitch
            if abs(x - prevX) < config.repeatTolerance && !samePitch { score -= config.repeatWeight }
        }
        if let targets = spec.targetX {
            var xsOfNote = [note.x]
            if case .line(let line) = note { xsOfNote += line.points.map(\.x) }
            var miss = 0.0
            for i in xsOfNote.indices { miss += abs(xsOfNote[i] - targets[min(i, targets.count - 1)]) }
            score -= config.pitchWeight * miss / Double(xsOfNote.count)
        }
        for partner in partners {
            let px = partner.note.x
            score -= config.symmetryWeight * abs(x - (1.0 - px))
            score += config.spreadWeight * min(abs(x - px), config.spreadCap)
        }
        return score
    }

    private func crowding(_ x: Double, _ t: Int64) -> Double {
        var sum = 0.0
        var i = lowerBound(t - ChartStats.simultaneousWindowMs) - 1
        var count = 0
        let sigma = config.clusterSigma
        while i >= 0 && count < config.clusterHistory {
            let d = (x - placed[i].lastX) / sigma
            sum += exp(-d * d)
            i -= 1
            count += 1
        }
        return sum
    }

    private func softOverlap(_ note: Note) -> Double {
        let shape = rules.shapeOf(note)
        var total = 0.0
        for other in nearby(shape.from, shape.to) {
            for ca in shape.targets {
                for cb in other.shape.targets {
                    let reach = ca.r + cb.r
                    let distance = hypot(ca.x - cb.x, ca.y - cb.y)
                    if distance < reach { total += (reach - distance) / reach }
                }
            }
        }
        return total
    }

    private func previousOf(_ t: Int64) -> Placed? {
        let index = lowerBound(t - ChartStats.simultaneousWindowMs) - 1
        return index >= 0 ? placed[index] : nil
    }

    private func lowerBound(_ t: Int64) -> Int {
        var low = 0
        var high = placed.count
        while low < high {
            let mid = (low + high) / 2
            if placed[mid].note.t < t { low = mid + 1 } else { high = mid }
        }
        return low
    }

    private func partnersOf(_ t: Int64) -> [Placed] {
        nearbyByTime(t - ChartStats.simultaneousWindowMs, t + ChartStats.simultaneousWindowMs)
            .filter { abs($0.note.t - t) <= ChartStats.simultaneousWindowMs }
    }

    private func nearby(_ from: Double, _ to: Double) -> [Placed] {
        nearbyByTime(Int64(from - longestMs) - 1, Int64(to + leadMs) + 1)
            .filter { $0.shape.from < to && from < $0.shape.to }
    }

    private func nearbyByTime(_ fromT: Int64, _ toT: Int64) -> ArraySlice<Placed> {
        let start = lowerBound(fromT)
        var end = start
        while end < placed.count && placed[end].note.t <= toT { end += 1 }
        return placed[start..<end]
    }

    static func candidateXs(_ step: Double) -> [Double] {
        let steps = ((0.5 - Geometry.xMin) / step).toInt()
        return (-steps...steps).map { round3(0.5 + Double($0) * step) }
            .filter { $0 >= Geometry.xMin && $0 <= Geometry.xMax }
    }
}

func round3(_ value: Double) -> Double { Double((value * 1000.0).roundToLong()) / 1000.0 }

func round1(_ value: Double) -> Double { Double((value * 10.0).roundToLong()) / 10.0 }

extension Note {
    func movedTo(_ x: Double) -> Note {
        if x == self.x { return self }
        switch self {
        case .tap(var n):
            n.x = x
            return .tap(n)
        case .hold(var n):
            n.x = x
            return .hold(n)
        case .line(var n):
            let shift = x - n.x
            n.x = x
            n.points = n.points.map { LinePoint(t: $0.t, x: round3($0.x + shift)) }
            return .line(n)
        }
    }

    func withEnabled(_ enabled: Bool) -> Note {
        switch self {
        case .tap(var n):
            n.enabled = enabled
            return .tap(n)
        case .hold(var n):
            n.enabled = enabled
            return .hold(n)
        case .line(var n):
            n.enabled = enabled
            return .line(n)
        }
    }
}

extension Sequence where Element == Note {
    /// Chart order: time, then x; equal notes keep their relative order.
    public func sortedInNoteOrder() -> [Note] {
        stableSorted { $0.t != $1.t ? $0.t < $1.t : $0.x < $1.x }
    }
}
