import RubatoCore
import RubatoGenerator

public enum RangePlan: Equatable, Sendable {
    case invalid(RangeProblem)
    case unchanged
    case immediate(hidden: Int, returning: Int)
    case needAnalysis(missing: [TimeSpan], hidden: Int, returning: Int)
    case noMusic(missing: [TimeSpan], reachable: TimeSpan?)
}

public enum RangeProblem: CaseIterable, Sendable {
    case tooShort
    case tooLong
    case beforeStart
    case beyondSong
}

public enum RangeRules {
    public static let minLengthMs: Int64 = 10_000
    public static let maxLengthMs: Int64 = 300_000

    public static func validate(_ startMs: Int64, _ endMs: Int64, songDurationMs: Int64? = nil) -> RangeProblem? {
        if startMs < 0 { return .beforeStart }
        if endMs < startMs || endMs - startMs < minLengthMs { return .tooShort }
        if endMs - startMs > maxLengthMs { return .tooLong }
        if let songDurationMs, endMs > songDurationMs { return .beyondSong }
        return nil
    }

    public static func plan(
        _ chart: Chart, oldStartMs: Int64, oldEndMs: Int64, newStartMs: Int64, newEndMs: Int64, hasMusic: Bool,
        songDurationMs: Int64? = nil
    ) -> RangePlan {
        if let problem = validate(newStartMs, newEndMs, songDurationMs: hasMusic ? songDurationMs : nil) {
            return .invalid(problem)
        }
        if newStartMs == oldStartMs && newEndMs == oldEndMs { return .unchanged }
        let missing = ChartGenerator.missingSpans(chart, rangeStartMs: newStartMs, rangeEndMs: newEndMs)
        if !missing.isEmpty && !hasMusic {
            return .noMusic(missing: missing, reachable: reachableSpan(chart, aroundMs: oldStartMs))
        }
        func inOld(_ t: Int64) -> Bool { t >= oldStartMs && t < oldEndMs }
        func inNew(_ t: Int64) -> Bool { t >= newStartMs && t < newEndMs }
        let enabled = chart.notes.filter(\.enabled)
        let hidden = enabled.count { inOld($0.t) && !inNew($0.t) }
        let returning = enabled.count { inNew($0.t) && !inOld($0.t) }
        return missing.isEmpty
            ? .immediate(hidden: hidden, returning: returning)
            : .needAnalysis(missing: missing, hidden: hidden, returning: returning)
    }

    public static func reachableSpan(_ chart: Chart, aroundMs: Int64) -> TimeSpan? {
        var merged: [TimeSpan] = []
        for span in chart.analyzed.stableSorted(by: { $0.startMs }) {
            if let last = merged.last, span.startMs <= last.endMs {
                merged[merged.count - 1] = TimeSpan(last.startMs, max(last.endMs, span.endMs))
            } else {
                merged.append(TimeSpan(span.startMs, span.endMs))
            }
        }
        return merged.first { aroundMs >= $0.startMs && aroundMs < $0.endMs }
    }

    public static func manualCount(_ chart: Chart) -> Int { chart.notes.count { $0.source == .manual } }
}
