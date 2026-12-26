import Foundation

public enum JudgeLine {
    public static let targetPeriodMs = 2_000.0
    public static let beatChoices = [2, 4, 8]

    public static func periodMs(bpm: Double, beatsPerPass: Int) -> Int64 {
        precondition(bpm > 0 && beatsPerPass > 0)
        return (60_000.0 * Double(beatsPerPass) / bpm).roundToLong()
    }

    public static func chooseBeatsPerPass(
        bpm: Double, targetMs: Double = targetPeriodMs, choices: [Int] = beatChoices
    ) -> Int {
        precondition(bpm > 0)
        return choices.min { abs(Double($0) * 60_000.0 - targetMs * bpm) < abs(Double($1) * 60_000.0 - targetMs * bpm) }!
    }

    public static func sweepFor(
        bpm: Double, beatsPerPass: Int, originMs: Int64,
        yTop: Double = Geometry.yTop, yBot: Double = Geometry.yBot, firstDir: SweepDirection = .down
    ) -> Sweep {
        Sweep(
            periodMs: periodMs(bpm: bpm, beatsPerPass: beatsPerPass), originMs: originMs,
            yTop: yTop, yBot: yBot, firstDir: firstDir)
    }
}

extension Sweep {
    public func passIndex(_ timeMs: Double) -> Int64 {
        Int64(((timeMs - Double(originMs)) / passMs).rounded(.down))
    }

    public func passStartMs(_ passIndex: Int64) -> Int64 { originMs + (Double(passIndex) * passMs).roundToLong() }

    public func directionAt(_ timeMs: Double) -> SweepDirection {
        floorMod(passIndex(timeMs), 2) == 0 ? firstDir : firstDir.opposite
    }

    public func yAt(_ timeMs: Double) -> Double {
        let phase = (timeMs - Double(originMs)) / passMs
        let fraction = phase - phase.rounded(.down)
        let span = yBot - yTop
        return directionAt(timeMs) == .down ? yTop + fraction * span : yBot - fraction * span
    }

    public func yAt(_ timeMs: Int64) -> Double { yAt(Double(timeMs)) }
}

extension Note {
    public func headY(_ sweep: Sweep) -> Double { sweep.yAt(t) }

    public func appearMs(_ sweep: Sweep, tPre: TPre = Geometry.defaultTPre) -> Double {
        Double(t) - tPre.passes * sweep.passMs
    }

    public func approachProgress(_ sweep: Sweep, nowMs: Double, tPre: TPre = Geometry.defaultTPre) -> Double {
        let appear = appearMs(sweep, tPre: tPre)
        return min(max((nowMs - appear) / (Double(t) - appear), 0.0), 1.0)
    }

    public func isInCurrentPass(_ sweep: Sweep, nowMs: Double) -> Bool {
        sweep.passIndex(nowMs) == sweep.passIndex(Double(t))
    }
}

extension LinePoint {
    public func y(_ sweep: Sweep) -> Double { sweep.yAt(t) }
}

public struct PlayPoint: Equatable, Sendable {
    public var x: Double
    public var y: Double

    public init(x: Double, y: Double) {
        self.x = x
        self.y = y
    }
}

extension LineNote {
    private static let maxCorners: Int64 = 64

    /// The way of the finger to each judged point: straight, with a corner where the judgement line turns.
    public func legs(_ sweep: Sweep) -> [[PlayPoint]] {
        var from = LinePoint(t: t, x: x)
        return points.map { to in
            var leg = [PlayPoint(x: from.x, y: sweep.yAt(from.t))]
            let first = sweep.passIndex(Double(from.t)) + 1
            let last = sweep.passIndex(Double(to.t))
            if first <= last && last - first < Self.maxCorners {
                for pass in first...last {
                    let turn = Double(sweep.originMs) + Double(pass) * sweep.passMs
                    if turn <= Double(from.t) || turn >= Double(to.t) { continue }
                    let share = (turn - Double(from.t)) / Double(to.t - from.t)
                    let direction = floorMod(pass, 2) == 0 ? sweep.firstDir : sweep.firstDir.opposite
                    leg.append(PlayPoint(x: from.x + (to.x - from.x) * share, y: direction == .down ? sweep.yTop : sweep.yBot))
                }
            }
            leg.append(PlayPoint(x: to.x, y: sweep.yAt(to.t)))
            from = to
            return leg
        }
    }
}
