import RubatoCore
import RubatoGenerator

@testable import RubatoEditing

enum EditFixtures {
    static let beat: Int64 = 500
    static let rangeEnd: Int64 = 30_000

    static func chart(_ notes: [Note] = [], base: Int? = nil) -> Chart {
        let beats = Array(stride(from: Int64(0), through: 60_000, by: Int(beat)))
        return Chart(
            geometryVersion: Geometry.version,
            timing: Timing(bpm: 120, variable: false, beats: beats, bars: beats.indices.filter { $0 % 4 == 0 }),
            sweep: Sweep(periodMs: 2_000, originMs: 0, yTop: Geometry.yTop, yBot: Geometry.yBot, firstDir: .down),
            density: Density(value: 1.0, base: base ?? notes.count { $0.source == .auto && $0.enabled }),
            analyzed: [AnalyzedSpan(startMs: 0, endMs: 60_000, gen: "1.0.0", cfg: 1)],
            notes: notes.sortedInNoteOrder())
    }

    static func state(_ notes: [Note] = [], end: Int64 = rangeEnd) -> EditState { EditState(chart(notes), 0, end) }

    static func auto(_ t: Int64, _ x: Double, importance: Double = 0.8, enabled: Bool = true) -> Note {
        .tap(TapNote(t: t, x: x, source: .auto, importance: importance, enabled: enabled))
    }
}

func manualTap(_ t: Int64, _ x: Double) -> Note { .tap(ChartEditing.manualTap(t, x)) }

func close(_ a: Double, _ b: Double, _ tolerance: Double) -> Bool { abs(a - b) <= tolerance }
