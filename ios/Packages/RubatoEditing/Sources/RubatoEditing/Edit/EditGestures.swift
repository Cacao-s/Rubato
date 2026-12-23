import RubatoCore
import RubatoGenerator

public enum SnapDivision: Int, CaseIterable, Sendable {
    case off = 0
    case whole = 1
    case half = 2
    case third = 3
    case quarter = 4

    public var division: Int { rawValue }

    public static let `default` = SnapDivision.half
}

public struct PassPage: Sendable {
    public let sweep: Sweep
    public let passIndex: Int64

    public init(_ sweep: Sweep, _ passIndex: Int64) {
        self.sweep = sweep
        self.passIndex = passIndex
    }

    public var startMs: Int64 { sweep.passStartMs(passIndex) }
    public var endMs: Int64 { startMs + sweep.periodMs }
    public var direction: SweepDirection { sweep.directionAt(Double(startMs) + 1.0) }

    public func contains(_ t: Int64) -> Bool { t >= startMs && t < endMs }

    public func labelSpan(rangeStartMs: Int64, rangeEndMs: Int64) -> (Int64, Int64) {
        let from = max(startMs, rangeStartMs)
        return (from, max(from, min(endMs, rangeEndMs)))
    }

    public func timeAtY(_ y: Double) -> Int64 {
        let span = sweep.yBot - sweep.yTop
        let fraction = direction == .down ? (y - sweep.yTop) / span : (sweep.yBot - y) / span
        return startMs + (min(max(fraction, 0.0), 1.0) * Double(sweep.periodMs)).roundToLong()
    }

    public func yAtTime(_ t: Int64) -> Double { sweep.yAt(t) }

    public var ySpeedPerMs: Double {
        (sweep.yBot - sweep.yTop) / Double(sweep.periodMs) * (direction == .down ? 1.0 : -1.0)
    }

    public static func at(_ sweep: Sweep, _ timeMs: Int64) -> PassPage {
        PassPage(sweep, sweep.passIndex(Double(timeMs)))
    }

    public static func minOverlapMs(_ sweep: Sweep) -> Int64 { sweep.periodMs / 8 }

    public static func visibleRange(_ sweep: Sweep, rangeStartMs: Int64, rangeEndMs: Int64) -> ClosedRange<Int64> {
        let minimum = minOverlapMs(sweep)
        var first = sweep.passIndex(Double(rangeStartMs))
        if sweep.passStartMs(first) + sweep.periodMs - rangeStartMs < minimum { first += 1 }
        var last = sweep.passIndex(Double(rangeEndMs - 1))
        if rangeEndMs - sweep.passStartMs(last) < minimum { last -= 1 }
        if first <= last { return first...last }
        let index = sweep.passIndex(Double(rangeStartMs))
        return index...index
    }
}

public final class GestureBuilder {
    private let chart: Chart
    public var snap: SnapDivision

    private let index: BeatIndex?
    private let placement: NotePlacement

    public init(_ chart: Chart, snap: SnapDivision = .default) {
        self.chart = chart
        self.snap = snap
        index = chart.timing.beats.count >= 2 ? BeatIndex(chart.timing.beats) : nil
        placement = NotePlacement(chart.sweep)
    }

    public func clearOfPause(_ note: Note) -> Note { placement.clearOfPause(note) }
    public func clearOfPause(_ note: TapNote) -> TapNote { placement.clearOfPause(note) }
    public func clearOfPause(_ note: HoldNote) -> HoldNote { placement.clearOfPause(note) }
    public func clearOfPause(_ note: LineNote) -> LineNote { placement.clearOfPause(note) }

    public func snapTime(_ t: Int64) -> Int64 {
        guard let index, snap != .off else { return t }
        return index.snap(t, division: snap.division)
    }

    public func beatMs(_ t: Int64) -> Int64 {
        index?.beatLengthAt(Double(t)).roundToLong() ?? (chart.sweep.periodMs / 4)
    }

    public func unitMs(_ t: Int64) -> Int64 {
        let division = snap == .off ? 4 : snap.division
        return max(1, beatMs(t) / Int64(division))
    }

    public func tap(_ t: Int64, _ x: Double) -> TapNote {
        clearOfPause(ChartEditing.manualTap(snapTime(t), x))
    }

    public func holdPaused(_ t: Int64, _ x: Double, _ dragEndT: Int64?) -> HoldNote {
        let head = snapTime(t)
        let duration = dragEndT.map { max(unitMs(head), snapTime($0) - head) } ?? beatMs(head)
        return clearOfPause(ChartEditing.manualHold(head, x, duration))
    }

    public func holdPlaying(_ pressT: Int64, _ releaseT: Int64, _ x: Double) -> Note {
        let head = snapTime(pressT)
        let duration = snapTime(releaseT) - head
        return clearOfPause(
            duration < beatMs(head) / 2
                ? Note.tap(ChartEditing.manualTap(head, x))
                : Note.hold(ChartEditing.manualHold(head, x, duration)))
    }

    public func nextGrid(_ t: Int64) -> Int64 {
        let fallback = t + chart.sweep.periodMs / 4
        guard let index else { return fallback }
        let end = t + 2 * beatMs(t)
        var k = firstStep(index, after: t)
        while true {
            let grid = time(index, k)
            if grid > end { return fallback }
            if grid > t { return grid }
            k += 1
        }
    }

    public func prevGrid(_ t: Int64) -> Int64 {
        let fallback = t - chart.sweep.periodMs / 4
        guard let index else { return fallback }
        let start = t - 2 * beatMs(t) - 1
        var k = firstStep(index, after: t)
        while time(index, k) > t - 1 { k -= 1 }
        let grid = time(index, k)
        return grid > start ? grid : fallback
    }

    public func gridBetween(_ startExclusive: Int64, _ endInclusive: Int64) -> [Int64] {
        guard let index, endInclusive > startExclusive else { return [] }
        var result: [Int64] = []
        var k = firstStep(index, after: startExclusive)
        while true {
            let t = time(index, k)
            if t > endInclusive { break }
            if t > startExclusive { result.append(t) }
            k += 1
        }
        return result
    }

    private var gridDivision: Double { Double(snap == .off ? SnapDivision.quarter.division : snap.division) }

    private func firstStep(_ index: BeatIndex, after t: Int64) -> Int64 {
        Int64((index.position(Double(t)) * gridDivision).rounded(.down)) + 1
    }

    private func time(_ index: BeatIndex, _ step: Int64) -> Int64 {
        index.timeAt(Double(step) / gridDivision).roundToLong()
    }
}

public final class LineRecorder {
    private let builder: GestureBuilder
    private let headT: Int64
    private let headX: Double
    private var points: [LinePoint] = []
    private var farthestT: Int64
    private var lastRawT: Int64
    private var lastRawX: Double
    private var lastGridT: Int64

    public init(_ builder: GestureBuilder, startT: Int64, startX: Double) {
        self.builder = builder
        headT = builder.snapTime(startT)
        headX = ChartEditing.clampX(startX)
        farthestT = startT
        lastRawT = startT
        lastRawX = startX
        lastGridT = headT
    }

    public var head: (Int64, Double) { (headT, headX) }

    public func update(_ t: Int64, _ x: Double) {
        if t <= farthestT { return }
        for grid in builder.gridBetween(lastGridT, t) {
            let f = t == lastRawT ? 1.0 : min(max(Double(grid - lastRawT) / Double(t - lastRawT), 0.0), 1.0)
            let gx = lastRawX + (x - lastRawX) * f
            points.append(LinePoint(t: grid, x: ChartEditing.clampX(gx)))
            lastGridT = grid
        }
        farthestT = t
        lastRawT = t
        lastRawX = x
    }

    public func preview() -> LineNote? {
        points.isEmpty ? nil : builder.clearOfPause(ChartEditing.manualLine(headT, headX, points))
    }

    public func finish() -> Note {
        if let line = preview() { return .line(line) }
        return .tap(builder.clearOfPause(ChartEditing.manualTap(headT, headX)))
    }
}

public enum NoteHitTest {
    private static let bodyPenalty = 0.001

    public static func find(
        _ notes: [Note], page: PassPage, x: Double, y: Double, hitRadius: Double
    ) -> Note? {
        var best: Note?
        var bestScore = Double.greatestFiniteMagnitude
        for note in notes where page.contains(note.t) {
            guard let score = score(note, page, x, y, hitRadius) else { continue }
            if score < bestScore {
                best = note
                bestScore = score
            }
        }
        return best
    }

    private static func score(_ note: Note, _ page: PassPage, _ x: Double, _ y: Double, _ hitRadius: Double) -> Double? {
        let sweep = page.sweep
        let head = Geometry.distance(note.x, sweep.yAt(note.t), x, y)
        var best = head <= hitRadius ? head : Double.greatestFiniteMagnitude
        switch note {
        case .tap:
            break
        case .hold(let hold):
            let y0 = sweep.yAt(hold.t)
            let tail = min(
                max(
                    y0 + (page.direction == .down ? 1.0 : -1.0) * Double(hold.durationMs) * abs(page.ySpeedPerMs), 0.0),
                1.0)
            let d = segmentDistance(
                hold.x * Geometry.aspect, y0, hold.x * Geometry.aspect, tail, x * Geometry.aspect, y)
            if d <= max(Geometry.holdWidth / 2, hitRadius * 0.6) { best = min(best, d + bodyPenalty) }
        case .line(let line):
            var px = line.x
            var py = sweep.yAt(line.t)
            for point in line.points {
                let qx = point.x
                let qy = sweep.yAt(point.t)
                let dot = Geometry.distance(qx, qy, x, y)
                if dot <= hitRadius { best = min(best, dot + bodyPenalty / 2) }
                let d = segmentDistance(px * Geometry.aspect, py, qx * Geometry.aspect, qy, x * Geometry.aspect, y)
                if d <= max(Geometry.lineWidth / 2, hitRadius * 0.6) { best = min(best, d + bodyPenalty) }
                px = qx
                py = qy
            }
        }
        return best == Double.greatestFiniteMagnitude ? nil : best
    }

    private static func segmentDistance(
        _ x1: Double, _ y1: Double, _ x2: Double, _ y2: Double, _ px: Double, _ py: Double
    ) -> Double {
        let dx = x2 - x1
        let dy = y2 - y1
        let lengthSquared = dx * dx + dy * dy
        let u =
            lengthSquared == 0.0 ? 0.0 : min(max(((px - x1) * dx + (py - y1) * dy) / lengthSquared, 0.0), 1.0)
        let cx = x1 + u * dx - px
        let cy = y1 + u * dy - py
        return (cx * cx + cy * cy).squareRoot()
    }
}
