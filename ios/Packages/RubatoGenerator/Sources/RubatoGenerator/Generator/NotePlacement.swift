import Foundation
import RubatoCore

public enum PlacementProblem: Int, CaseIterable, Sendable {
    case outOfBounds
    case lineTooFlat
    case tooManySimultaneous
    case coveredByLong
    case coversOthers
    case tooClose

    public var ordinal: Int { rawValue }
}

public struct PlacementCheck: Equatable, Sendable {
    public var problem: PlacementProblem?
    public var blockers: [Note]

    public init(_ problem: PlacementProblem?, blockers: [Note] = []) {
        self.problem = problem
        self.blockers = blockers
    }

    public var ok: Bool { problem == nil }

    public static let ok = PlacementCheck(nil)
}

public struct NotePlacement: Sendable {
    public static let coverMargin = 0.01

    public let sweep: Sweep
    public let tPre: TPre
    private let leadMs: Double
    private let speedPerMs: Double

    public init(_ sweep: Sweep, tPre: TPre = Geometry.defaultTPre) {
        self.sweep = sweep
        self.tPre = tPre
        leadMs = tPre.passes * sweep.passMs
        speedPerMs = (sweep.yBot - sweep.yTop) / sweep.passMs
    }

    public func check(
        _ note: Note, _ others: [Note], maxSimultaneous: Int = ChartStats.maxSimultaneousManual
    ) -> PlacementCheck {
        if !inBounds(note) { return PlacementCheck(.outOfBounds) }
        if isTooFlat(note) { return PlacementCheck(.lineTooFlat) }
        if let blockers = simultaneousBlockers(note, others, limit: maxSimultaneous) {
            return PlacementCheck(.tooManySimultaneous, blockers: blockers)
        }
        let shape = shapeOf(note)
        var worst: PlacementProblem?
        var blockers: [Note] = []
        for other in others {
            guard let problem = conflict(shape, shapeOf(other)) else { continue }
            if worst.map({ problem.ordinal < $0.ordinal }) ?? true {
                worst = problem
                blockers = [other]
            } else if problem == worst {
                blockers.append(other)
            }
        }
        return worst == nil ? .ok : PlacementCheck(worst, blockers: blockers)
    }

    public func inBounds(_ note: Note) -> Bool {
        if !Self.inRange(note.x) || underPause(note.x, note.t) { return false }
        guard case .line(let line) = note else { return true }
        return line.points.allSatisfy { Self.inRange($0.x) && !underPause($0.x, $0.t) }
    }

    private func underPause(_ x: Double, _ t: Int64) -> Bool { Geometry.touchesPause(x, sweep.yAt(t)) }

    public func clearOfPause(_ note: Note) -> Note {
        switch note {
        case .tap(let n): .tap(clearOfPause(n))
        case .hold(let n): .hold(clearOfPause(n))
        case .line(let n): .line(clearOfPause(n))
        }
    }

    public func clearOfPause(_ note: TapNote) -> TapNote {
        var note = note
        note.x = pushedX(note.x, note.t)
        return note
    }

    public func clearOfPause(_ note: HoldNote) -> HoldNote {
        var note = note
        note.x = pushedX(note.x, note.t)
        return note
    }

    public func clearOfPause(_ note: LineNote) -> LineNote {
        var note = note
        note.x = pushedX(note.x, note.t)
        note.points = note.points.map { LinePoint(t: $0.t, x: pushedX($0.x, $0.t)) }
        return note
    }

    private func pushedX(_ x: Double, _ t: Int64) -> Double {
        let min = Geometry.pauseClearX(sweep.yAt(t))
        return x >= min ? x : (min * 1000.0).rounded(.up) / 1000.0
    }

    public func isTooFlat(_ note: Note) -> Bool {
        guard case .line(let line) = note else { return false }
        return line.firstFlatSegment(sweep) >= 0
    }

    public func simultaneousBlockers(_ note: Note, _ others: [Note], limit: Int) -> [Note]? {
        var moments: Set<Int64> = [note.t]
        for other in others where together(note, other.t) { moments.insert(other.t) }
        for moment in moments.sorted() {
            let counted = others.filter { together($0, moment) }
            if counted.count + 1 > limit { return counted }
        }
        return nil
    }

    private func together(_ note: Note, _ moment: Int64) -> Bool {
        abs(note.t - moment) <= ChartStats.simultaneousWindowMs || (note.t < moment && moment <= note.endMs)
    }

    func shapeOf(_ note: Note) -> Shape {
        let headY = sweep.yAt(note.t)
        let headX = note.x * Geometry.aspect
        let head = Circle(x: headX, y: headY, r: Geometry.noteRadius)
        var targets = [head]
        var body: [Capsule] = []
        switch note {
        case .tap: break
        case .hold(let hold):
            let sign = sweep.directionAt(Double(hold.t)) == .down ? 1.0 : -1.0
            let tail = min(max(headY + sign * Double(hold.durationMs) * speedPerMs, 0.0), 1.0)
            body.append(Capsule(x1: headX, y1: headY, x2: headX, y2: tail, halfWidth: Geometry.holdWidth / 2))
        case .line(let line):
            for leg in line.legs(sweep) {
                for (a, b) in zip(leg, leg.dropFirst()) {
                    body.append(
                        Capsule(
                            x1: a.x * Geometry.aspect, y1: a.y, x2: b.x * Geometry.aspect, y2: b.y,
                            halfWidth: Geometry.lineWidth / 2))
                }
                let stop = leg[leg.count - 1]
                targets.append(Circle(x: stop.x * Geometry.aspect, y: stop.y, r: Geometry.lineDotRadius))
            }
        }
        return Shape(note: note, from: Double(note.t) - leadMs, to: Double(note.endMs), targets: targets, body: body)
    }

    func conflict(_ a: Shape, _ b: Shape) -> PlacementProblem? {
        if !(a.from < b.to && b.from < a.to) { return nil }
        if b.body.contains(where: { segment in a.targets.contains { covers(segment, $0) } }) { return .coveredByLong }
        if a.body.contains(where: { segment in b.targets.contains { covers(segment, $0) } }) { return .coversOthers }
        for ca in a.targets {
            for cb in b.targets {
                let dx = ca.x - cb.x
                let dy = ca.y - cb.y
                let limit = (ca.r + cb.r) * (1 - Geometry.tapOverlapEpsilon)
                if dx * dx + dy * dy < limit * limit { return .tooClose }
            }
        }
        return nil
    }

    private func covers(_ segment: Capsule, _ target: Circle) -> Bool {
        let reach = segment.halfWidth + target.r + Self.coverMargin
        return segment.distanceSquared(target.x, target.y) < reach * reach
    }

    public static func clampX(_ x: Double) -> Double { min(max(x, Geometry.xMin), Geometry.xMax) }

    private static func inRange(_ x: Double) -> Bool { x >= Geometry.xMin - 1e-9 && x <= Geometry.xMax + 1e-9 }
}

struct Shape {
    let note: Note
    let from: Double
    let to: Double
    let targets: [Circle]
    let body: [Capsule]
}

struct Circle {
    let x: Double
    let y: Double
    let r: Double
}

struct Capsule {
    let x1: Double
    let y1: Double
    let x2: Double
    let y2: Double
    let halfWidth: Double

    func distanceSquared(_ px: Double, _ py: Double) -> Double {
        let dx = x2 - x1
        let dy = y2 - y1
        let lengthSquared = dx * dx + dy * dy
        let u = lengthSquared == 0 ? 0.0 : min(max(((px - x1) * dx + (py - y1) * dy) / lengthSquared, 0.0), 1.0)
        let cx = x1 + u * dx - px
        let cy = y1 + u * dy - py
        return cx * cx + cy * cy
    }
}
