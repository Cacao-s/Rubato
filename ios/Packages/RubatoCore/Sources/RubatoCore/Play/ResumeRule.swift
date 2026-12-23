public enum ResumeRule {
    public static let minRewindMs = 2_000.0
    public static let countdownBeats = 3

    public static func rewindMs(sweepPeriodMs: Int64, tPre: TPre) -> Double {
        max(tPre.passes * Double(sweepPeriodMs), minRewindMs)
    }

    public static func resumeFromMs<C: Collection>(
        pauseMs: Double, sweepPeriodMs: Int64, tPre: TPre, activeStartsMs: C, sessionStartMs: Double
    ) -> Double where C.Element == Int64 {
        let rewind = rewindMs(sweepPeriodMs: sweepPeriodMs, tPre: tPre)
        var target = pauseMs - rewind
        for start in activeStartsMs { target = min(target, Double(start) - rewind) }
        return max(target, sessionStartMs)
    }

    public static func countdownAt(nowMs: Double, resumeEndMs: Double, beatMs: Double) -> Int {
        if nowMs >= resumeEndMs || beatMs <= 0 { return 0 }
        let remaining = resumeEndMs - nowMs
        if remaining > Double(countdownBeats) * beatMs { return 0 }
        return min(max(Int((remaining / beatMs).rounded(.up)), 1), countdownBeats)
    }
}
