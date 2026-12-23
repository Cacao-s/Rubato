import RubatoCore

enum Seam {
    private static let beatsPerBar = 4

    static func mergeTiming(
        _ chart: Chart, _ span: TimeSpan, _ input: AnalysisInput, _ config: GeneratorConfig
    ) throws -> Timing {
        let old = chart.timing.beats
        let oldBars = Set(chart.timing.bars.map { old[$0] })
        let (fresh, freshBars) = songBeats(input)
        let pad = config.seamPadBeats
        let joinsLeft = chart.analyzed.contains { $0.endMs == span.startMs }
        let joinsRight = chart.analyzed.contains { $0.startMs == span.endMs }
        let kept = old.filter { $0 <= span.startMs || $0 >= span.endMs }
        let before = kept.filter { $0 <= span.startMs }
        let after = kept.filter { $0 >= span.endMs }

        let gap: [Int64]
        let gapBars: Set<Int64>
        let interval: Double
        if joinsLeft && before.count >= 2 {
            interval = medianInterval(before.suffix(5))
            let last = before[before.count - 1]
            let extra = joinsRight ? 0 : pad
            if aligned(fresh, old, seam: span.startMs, reachMs: Double(pad) * interval, toleranceMs: config.seamBeatToleranceMs) {
                gap = takeThrough(fresh.filter { Double($0) > Double(last) + interval / 2 }, span.endMs, extra)
            } else {
                gap = extrapolate(last, interval, span.endMs, extra)
            }
            if let barAt = before.lastIndex(where: { oldBars.contains($0) }) {
                gapBars = Set(
                    gap.enumerated().filter { (before.count - 1 - barAt + $0.offset + 1) % beatsPerBar == 0 }
                        .map(\.element))
            } else {
                gapBars = freshBars
            }
        } else if joinsRight && after.count >= 2 {
            interval = medianInterval(after.prefix(5))
            let first = after[0]
            let extra = joinsLeft ? 0 : pad
            if aligned(fresh, old, seam: span.endMs, reachMs: Double(pad) * interval, toleranceMs: config.seamBeatToleranceMs) {
                gap = takeThrough(
                    fresh.filter { Double($0) < Double(first) - interval / 2 }.reversed(), span.startMs, extra,
                    forward: false
                ).reversed()
            } else {
                gap = extrapolate(first, -interval, span.startMs, extra).reversed()
            }
            if let barAt = after.firstIndex(where: { oldBars.contains($0) }) {
                let count = gap.count
                gapBars = Set(
                    gap.enumerated().filter { (barAt + count - $0.offset) % beatsPerBar == 0 }.map(\.element))
            } else {
                gapBars = freshBars
            }
        } else {
            let noBeat = NoRhythmException("no beat in \(span.startMs)..\(span.endMs)")
            if fresh.count < 2 { throw noBeat }
            interval = medianInterval(fresh[...])
            let first = fresh.firstIndex { $0 >= span.startMs } ?? fresh.count
            let last = fresh.lastIndex { $0 < span.endMs } ?? -1
            if last < first { throw noBeat }
            gap = Array(fresh[max(0, first - pad)...min(fresh.count - 1, last + pad)])
            gapBars = freshBars
        }

        let tooClose = interval / 2
        let added = gap.filter { g in g >= 0 && !kept.contains { Double(abs($0 - g)) < tooClose } }
        let merged = (kept + added).sorted()
        let barTimes = oldBars.intersection(kept).union(gapBars.intersection(added))
        return Timing(
            bpm: chart.timing.bpm, variable: chart.timing.variable, beats: merged,
            bars: merged.indices.filter { barTimes.contains(merged[$0]) })
    }

    private static func aligned(
        _ fresh: [Int64], _ old: [Int64], seam: Int64, reachMs: Double, toleranceMs: Int64
    ) -> Bool {
        let near = fresh.filter { Double(abs($0 - seam)) <= reachMs }
        let oldNear = old.filter { Double(abs($0 - seam)) <= reachMs + Double(toleranceMs) }
        if near.isEmpty || oldNear.isEmpty { return false }
        let diffs = near.map { n in oldNear.map { abs($0 - n) }.min()! }.sorted()
        return diffs[diffs.count / 2] <= toleranceMs
    }

    private static func takeThrough(_ beats: [Int64], _ limit: Int64, _ extra: Int, forward: Bool = true) -> [Int64] {
        var result: [Int64] = []
        var beyond = 0
        for beat in beats {
            if forward ? beat >= limit : beat < limit {
                if beyond >= extra { break }
                beyond += 1
            }
            result.append(beat)
        }
        return result
    }

    private static func extrapolate(_ from: Int64, _ step: Double, _ limit: Int64, _ extra: Int) -> [Int64] {
        var result: [Int64] = []
        var k = 1
        var beyond = 0
        while true {
            let t = (Double(from) + Double(k) * step).roundToLong()
            if step > 0 ? t >= limit : t < limit {
                if beyond >= extra || t < 0 { break }
                beyond += 1
            }
            result.append(t)
            k += 1
        }
        return result
    }

    private static func medianInterval(_ beats: ArraySlice<Int64>) -> Double {
        let intervals = zip(beats, beats.dropFirst()).map { Double($1 - $0) }.sorted()
        return intervals[intervals.count / 2]
    }
}
