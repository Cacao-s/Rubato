import RubatoCore

public struct VoiceSmoothing: Equatable, Sendable {
    public var threshold: Float
    public var minSegmentMs: Int

    public init(threshold: Float = 0.2, minSegmentMs: Int = 1_900) {
        self.threshold = threshold
        self.minSegmentMs = minSegmentMs
    }
}

public enum VoiceSmoother {
    public static func segments(
        _ scores: [Float], hopMs: Double, durationMs: Int, params: VoiceSmoothing = VoiceSmoothing()
    ) -> [VoiceSegment] {
        precondition(hopMs > 0, "hopMs must be positive: \(hopMs)")
        let n = scores.count
        if n == 0 || durationMs <= 0 { return [] }
        func boundaryMs(_ k: Int) -> Int { k >= n ? durationMs : min((Double(k) * hopMs).roundToInt(), durationMs) }

        var runs: [Run] = []
        for k in 0..<n {
            let vocal = scores[k] >= params.threshold
            if let last = runs.last, last.vocal == vocal {
                runs[runs.count - 1].end = k + 1
            } else {
                runs.append(Run(start: k, end: k + 1, vocal: vocal))
            }
        }

        while runs.count > 1 {
            var shortest = -1
            var shortestMs = Int.max
            for (i, run) in runs.enumerated() {
                let ms = boundaryMs(run.end) - boundaryMs(run.start)
                if ms < params.minSegmentMs && ms < shortestMs {
                    shortest = i
                    shortestMs = ms
                }
            }
            if shortest < 0 { break }
            flipAndMerge(&runs, shortest)
        }

        return runs.map { run in
            var sum = 0.0
            for k in run.start..<run.end { sum += Double(scores[k]) }
            let mean = min(max(Float(sum / Double(run.end - run.start)), 0), 1)
            return VoiceSegment(
                startMs: boundaryMs(run.start), endMs: boundaryMs(run.end),
                vocal: run.vocal, confidence: run.vocal ? mean : 1 - mean)
        }.filter { $0.endMs > $0.startMs }
    }

    private struct Run {
        let start: Int
        var end: Int
        var vocal: Bool
    }

    private static func flipAndMerge(_ runs: inout [Run], _ index: Int) {
        runs[index].vocal.toggle()
        if index + 1 < runs.count && runs[index + 1].vocal == runs[index].vocal {
            runs[index].end = runs[index + 1].end
            runs.remove(at: index + 1)
        }
        if index > 0 && runs[index - 1].vocal == runs[index].vocal {
            runs[index - 1].end = runs[index].end
            runs.remove(at: index)
        }
    }
}
