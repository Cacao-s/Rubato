import RubatoCore
import Testing

@testable import RubatoGenerator

enum Fixtures {
    static let beat: Int64 = 500

    static func grid(
        bpm: Double = 120.0, fromMs: Int64 = 0, untilMs: Int64 = 40_000, shiftMs: Int64 = 0, barPhase: Int = 0
    ) -> BeatGrid {
        let beat = 60_000.0 / bpm
        var times: [Double] = []
        var t = Double(fromMs) + Double(shiftMs)
        while t < Double(untilMs) {
            times.append(t / 1000.0)
            t += beat
        }
        return BeatGrid(
            bpm: bpm, tempoEstimate: bpm, variable: false, beatFrames: times.map { ($0 * 200).roundToInt() },
            beatTimesSec: times, downbeatIndices: Array(stride(from: barPhase, to: times.count, by: 4)))
    }

    static func onset(_ ms: Int64, _ band: OnsetBand = .full, _ strength: Float = 5) -> Onset {
        Onset(frame: Int(ms / 5), timeSec: Double(ms) / 1000.0, strength: strength, band: band)
    }

    static func note(_ startMs: Int64, _ lengthMs: Int64, _ midi: Int, _ amplitude: Float = 0.5) -> PitchNote {
        PitchNote(startMs: Int(startMs), endMs: Int(startMs + lengthMs), midi: midi, amplitude: amplitude)
    }

    static func vocal(_ startMs: Int64, _ endMs: Int64, vocal: Bool = true) -> VoiceSegment {
        VoiceSegment(startMs: Int(startMs), endMs: Int(endMs), vocal: vocal, confidence: 0.9)
    }

    static func onsetsFor(_ notes: [PitchNote]) -> [Onset] { notes.map { onset(Int64($0.startMs)) } }

    static func drums(_ fromMs: Int64, _ untilMs: Int64, strongHeads: Bool = false) -> [Onset] {
        var result: [Onset] = []
        for (i, t) in stride(from: fromMs, to: untilMs, by: Int(beat)).enumerated() {
            result.append(onset(t, .low, i % 4 == 0 && strongHeads ? 9 : 5))
            if i % 2 == 1 { result.append(onset(t, .mid, 5)) }
            result.append(onset(t, .high, 3))
            result.append(onset(t + beat / 2, .high, 3))
            result.append(onset(t, .full, 6))
        }
        return result
    }

    static func assertPlayable(
        _ chart: Chart, _ rangeStartMs: Int64, _ rangeEndMs: Int64,
        maxSimultaneous: Int = ChartStats.maxSimultaneousAuto, sourceLocation: SourceLocation = #_sourceLocation
    ) {
        #expect(ChartValidator.problems(chart) == [], sourceLocation: sourceLocation)
        #expect(
            ChartValidator.rangeProblems(chart, rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs) == [],
            sourceLocation: sourceLocation)
        let enabled = chart.notes.filter(\.enabled)
        #expect(ChartStats.maxSimultaneous(enabled) <= maxSimultaneous, sourceLocation: sourceLocation)
        assertNoConflicts(chart, enabled, maxSimultaneous, sourceLocation: sourceLocation)
    }

    static func assertNoConflicts(
        _ chart: Chart, _ enabled: [Note], _ maxSimultaneous: Int, sourceLocation: SourceLocation = #_sourceLocation
    ) {
        let placement = NotePlacement(chart.sweep)
        for i in enabled.indices {
            var others = enabled
            others.remove(at: i)
            let check = placement.check(enabled[i], others, maxSimultaneous: maxSimultaneous)
            #expect(check.ok, "\(enabled[i]): \(check)", sourceLocation: sourceLocation)
        }
    }

    static func beats(_ from: Int64, _ through: Int64, by step: Int64 = beat) -> [Int64] {
        Array(stride(from: from, through: through, by: Int(step)))
    }
}

extension Note {
    var asTap: TapNote? { if case .tap(let n) = self { n } else { nil } }
    var asHold: HoldNote? { if case .hold(let n) = self { n } else { nil } }
    var asLine: LineNote? { if case .line(let n) = self { n } else { nil } }
}

extension [Note] {
    var enabledNotes: [Note] { filter(\.enabled) }
    var lines: [LineNote] { compactMap(\.asLine) }

    func within(_ from: Int64, _ to: Int64) -> [Note] { filter { $0.t >= from && $0.t <= to } }
}
