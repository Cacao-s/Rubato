import RubatoCore

/// 120 BPM, one pass every two seconds, no music: the fixed chart of the Kotlin tests.
enum DemoChart {
    static let rangeStartMs: Int64 = 0
    static let rangeEndMs: Int64 = 34_000
    private static let bpm = 120.0

    static func build() -> Chart {
        var notes: [Note] = []
        func tap(_ t: Int64, _ x: Double) { notes.append(.tap(TapNote(t: t, x: x, importance: 0.5))) }
        func hold(_ t: Int64, _ x: Double, _ length: Int64) {
            notes.append(.hold(HoldNote(t: t, x: x, durationMs: length, importance: 0.5)))
        }

        for i in 0..<12 { tap(2_000 + Int64(i) * 500, i % 2 == 0 ? 0.3 : 0.7) }
        tap(8_000, 0.25)
        tap(8_000, 0.75)
        hold(9_000, 0.3, 1_500)
        tap(9_500, 0.7)
        tap(10_000, 0.7)
        tap(11_000, 0.5)
        notes.append(line(12_000, 0.30, 13_500, 0.60, 6))
        notes.append(line(14_000, 0.72, 15_500, 0.45, 6))
        notes.append(line(16_750, 0.40, 17_950, 0.66, 5))
        notes.append(line(18_000, 0.66, 18_750, 0.80, 3))
        hold(20_000, 0.5, 3_000)
        tap(21_000, 0.2)
        tap(22_000, 0.8)
        for i in 0..<8 {
            let t = 24_000 + Int64(i) * 1_000
            if i % 4 == 0 {
                tap(t, 0.3)
                tap(t, 0.7)
            } else {
                tap(t, i % 2 == 0 ? 0.4 : 0.6)
            }
            if i % 4 == 2 { hold(t + 500, i % 2 == 0 ? 0.75 : 0.25, 400) }
        }
        notes = notes.stableSorted { $0.t }

        let beats = (0..<(rangeEndMs / 500)).map { $0 * 500 }
        return Chart(
            geometryVersion: Geometry.version,
            timing: Timing(bpm: bpm, variable: false, beats: beats, bars: beats.indices.filter { $0 % 4 == 0 }),
            sweep: JudgeLine.sweepFor(bpm: bpm, beatsPerPass: JudgeLine.chooseBeatsPerPass(bpm: bpm), originMs: 0),
            density: Density(value: 1, base: notes.count),
            analyzed: [AnalyzedSpan(startMs: rangeStartMs, endMs: rangeEndMs, gen: "demo", cfg: 1)], notes: notes)
    }

    private static func line(_ t0: Int64, _ x0: Double, _ t1: Int64, _ x1: Double, _ points: Int) -> Note {
        .line(
            LineNote(
                t: t0, x: x0,
                points: (1...points).map { i in
                    let f = Double(i) / Double(points)
                    return LinePoint(t: t0 + Int64(Double(t1 - t0) * f), x: x0 + (x1 - x0) * f)
                }, importance: 0.5))
    }
}
