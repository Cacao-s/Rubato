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
        Int64(((timeMs - Double(originMs)) / Double(periodMs)).rounded(.down))
    }

    public func passStartMs(_ passIndex: Int64) -> Int64 { originMs + passIndex * periodMs }

    public func directionAt(_ timeMs: Double) -> SweepDirection {
        floorMod(passIndex(timeMs), 2) == 0 ? firstDir : firstDir.opposite
    }

    public func yAt(_ timeMs: Double) -> Double {
        let phase = (timeMs - Double(originMs)) / Double(periodMs)
        let fraction = phase - phase.rounded(.down)
        let span = yBot - yTop
        return directionAt(timeMs) == .down ? yTop + fraction * span : yBot - fraction * span
    }

    public func yAt(_ timeMs: Int64) -> Double { yAt(Double(timeMs)) }
}

extension Note {
    public func headY(_ sweep: Sweep) -> Double { sweep.yAt(t) }

    public func appearMs(_ sweep: Sweep, tPre: TPre = Geometry.defaultTPre) -> Double {
        Double(t) - tPre.passes * Double(sweep.periodMs)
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
