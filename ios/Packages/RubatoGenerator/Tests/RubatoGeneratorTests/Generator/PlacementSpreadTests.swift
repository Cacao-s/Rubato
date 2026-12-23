import Foundation
import RubatoCore
import Testing

@testable import RubatoGenerator

@Suite(.timeLimit(.minutes(5)))
struct PlacementSpreadTests {
    private static let beat: Int64 = 375
    private static let start: Int64 = 2_000
    private static let end: Int64 = 62_000
    private static let songEnd = end + 8 * beat
    private static let width = Geometry.xMax - Geometry.xMin

    private static let chart = Result { try generate(drumInput()) }

    private static func drumInput() -> AnalysisInput {
        var onsets: [Onset] = []
        for (n, t) in Fixtures.beats(0, songEnd - 1, by: beat).enumerated() {
            onsets.append(Fixtures.onset(t, .low, n % 4 == 0 ? 9 : 5))
            if n % 2 == 1 { onsets.append(Fixtures.onset(t, .mid, 5)) }
            if n % 2 == 0 { onsets.append(Fixtures.onset(t + beat / 2, .mid, 4)) }
            onsets.append(Fixtures.onset(t, .high, 3))
            onsets.append(Fixtures.onset(t + beat / 2, .high, 3))
            onsets.append(Fixtures.onset(t, .full, 6))
        }
        return AnalysisInput(onsets: onsets, beats: Fixtures.grid(bpm: 160.0, untilMs: songEnd))
    }

    private static func generate(_ input: AnalysisInput) throws -> Chart {
        try ChartGenerator.generate(input, rangeStartMs: start, rangeEndMs: end).chart
    }

    private func enabled() throws -> [Note] { try Self.chart.get().notes.enabledNotes }

    private func quantile(_ sorted: [Double], _ q: Double) -> Double { sorted[Int(Double(sorted.count - 1) * q)] }

    @Test func realisticDensityStaysRealistic() throws {
        Fixtures.assertPlayable(try Self.chart.get(), Self.start, Self.end)
        let per10s = Double(try enabled().count) / (Double(Self.end - Self.start) / 10_000.0)
        #expect((30.0...45.0).contains(per10s))
    }

    @Test func enabledNotesUseTheWholeWidth() throws {
        let xs = try enabled().map(\.x).sorted()
        #expect(quantile(xs, 0.75) - quantile(xs, 0.25) >= 0.4 * Self.width)
        #expect(quantile(xs, 0.95) - quantile(xs, 0.05) >= 0.75 * Self.width)
        #expect(xs[0] <= Geometry.xMin + 0.1 * Self.width)
        #expect(xs[xs.count - 1] >= Geometry.xMax - 0.1 * Self.width)
    }

    @Test func sungMelodyAlsoUsesTheWidth() throws {
        let random = KotlinRandom(7)
        var midi = 64
        let melody = Fixtures.beats(Self.start, Self.end - 1, by: Self.beat).map { t in
            midi = min(max(midi + random.nextInt(-4, 5), 55), 74)
            return Fixtures.note(t, 300, midi)
        }
        let input = AnalysisInput(
            onsets: Fixtures.onsetsFor(melody), beats: Fixtures.grid(bpm: 160.0, untilMs: Self.songEnd),
            pitchNotes: melody, voiceSegments: [Fixtures.vocal(0, Self.songEnd)])
        let chart = try Self.generate(input)
        Fixtures.assertPlayable(chart, Self.start, Self.end)
        let xs = chart.notes.enabledNotes.map(\.x).sorted()
        #expect(quantile(xs, 0.75) - quantile(xs, 0.25) >= 0.25 * Self.width)
        #expect(quantile(xs, 0.95) - quantile(xs, 0.05) >= 0.5 * Self.width)
    }

    @Test func noteBinsAreAllUsed() throws {
        let xs = try enabled().map(\.x)
        var bins = [Int](repeating: 0, count: 5)
        for x in xs { bins[min(max(Int((x - Geometry.xMin) / Self.width * 5), 0), 4)] += 1 }
        #expect(bins.allSatisfy { Double($0) >= 0.08 * Double(xs.count) }, "\(bins)")
    }

    @Test func overlapsStayRareAndShallow() throws {
        let sweep = try Self.chart.get().sweep
        let taps = try enabled().compactMap(\.asTap)
        var pairs = 0
        var overlapping = 0
        var deepest = 0.0
        for i in taps.indices {
            var j = i + 1
            while j < taps.count && taps[j].t - taps[i].t < sweep.periodMs {
                let dy = sweep.yAt(taps[i].t) - sweep.yAt(taps[j].t)
                let distance = hypot((taps[i].x - taps[j].x) * Geometry.aspect, dy)
                let depth = 1.0 - distance / (2 * Geometry.noteRadius)
                pairs += 1
                if depth > 0 { overlapping += 1 }
                deepest = max(deepest, depth)
                j += 1
            }
        }
        #expect(Double(overlapping) / Double(pairs) <= 0.1)
        #expect(deepest <= 0.1)
    }

    @Test func neighboursAreReachable() throws {
        let enabled = try enabled().stableSorted(by: \.t)
        var jumps: [Double] = []
        var speeds: [Double] = []
        for (a, b) in zip(enabled, enabled.dropFirst()) where b.t - a.endMs > 30 {
            let jump = abs(b.x - (a.asLine?.points.last?.x ?? a.x))
            jumps.append(jump)
            speeds.append(jump / (Double(b.t - a.endMs) / 1000.0))
        }
        jumps.sort()
        speeds.sort()
        #expect(quantile(jumps, 0.5) <= 0.3)
        #expect(quantile(jumps, 0.9) <= 0.6)
        #expect(quantile(speeds, 0.9) <= 2.0)
    }
}
