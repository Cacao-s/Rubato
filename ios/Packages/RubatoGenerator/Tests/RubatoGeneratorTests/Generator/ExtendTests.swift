import RubatoCore
import Testing

@testable import RubatoGenerator

@Suite(.timeLimit(.minutes(5)))
struct ExtendTests {
    private static let beat = Fixtures.beat
    private let beat = Fixtures.beat
    private let song = Self.makeSong()

    private static func makeSong() -> AnalysisInput {
        let melody = Fixtures.beats(0, 39_999).enumerated().map { Fixtures.note($1, 300, [60, 62, 64, 62, 67][$0 % 5]) }
        return AnalysisInput(
            onsets: Fixtures.drums(0, 40_000) + Fixtures.onsetsFor(melody),
            beats: Fixtures.grid(),
            pitchNotes: melody,
            voiceSegments: (0..<5).map {
                Fixtures.vocal(Int64($0) * 8_000, Int64($0) * 8_000 + 8_000, vocal: $0 % 2 == 0)
            })
    }

    private func slice(_ fromMs: Int64, _ untilMs: Int64, shiftBeatsMs: Int64 = 0) -> AnalysisInput {
        let from = max(fromMs - 4 * beat, 0)
        let to = untilMs + 4 * beat
        let window = from..<to
        return AnalysisInput(
            onsets: song.onsets.filter { window.contains(Int64($0.timeMs)) }.map {
                var onset = $0
                onset.timeSec -= Double(from) / 1000.0
                return onset
            },
            beats: Fixtures.grid(fromMs: 0, untilMs: to - from, shiftMs: shiftBeatsMs),
            pitchNotes: song.pitchNotes.filter { window.contains(Int64($0.startMs)) }.map {
                var note = $0
                note.startMs -= Int(from)
                note.endMs -= Int(from)
                return note
            },
            voiceSegments: song.voiceSegments.map {
                var segment = $0
                segment.startMs -= Int(from)
                segment.endMs -= Int(from)
                return segment
            },
            audioStartMs: from)
    }

    private func generate(_ from: Int64, _ to: Int64) throws -> Chart {
        try ChartGenerator.generate(song, rangeStartMs: from, rangeEndMs: to).chart
    }

    private func extend(
        _ chart: Chart, _ span: TimeSpan, _ input: AnalysisInput, _ from: Int64, _ to: Int64
    ) throws -> Chart {
        try ChartGenerator.extend(chart, span: span, input: input, rangeStartMs: from, rangeEndMs: to).chart
    }

    private func added(_ chart: Chart, _ old: Chart) -> [Note] { chart.notes.filter { !old.notes.contains($0) } }

    private func isEven(_ beats: [Int64]) -> Bool { zip(beats, beats.dropFirst()).allSatisfy { $1 - $0 == beat } }

    @Test func wideningTheEndOnlyAddsNotesInTheNewPart() throws {
        let old = try generate(2_000, 16_000)
        #expect(
            ChartGenerator.missingSpans(old, rangeStartMs: 2_000, rangeEndMs: 26_000) == [TimeSpan(16_000, 26_000)])
        let chart = try extend(old, TimeSpan(16_000, 26_000), slice(16_000, 26_000), 2_000, 26_000)
        Fixtures.assertPlayable(chart, 2_000, 26_000)

        #expect(old.notes.allSatisfy { chart.notes.contains($0) })
        let added = added(chart, old)
        #expect(!added.isEmpty)
        #expect(added.allSatisfy { (16_000..<26_000).contains($0.t) })
        for note in added {
            #expect(!old.notes.contains { note.t >= $0.t - beat && note.t <= $0.endMs + beat })
        }

        #expect(isEven(chart.timing.beats))
        #expect(chart.timing.bars.allSatisfy { chart.timing.beats[$0] % 2_000 == 0 })
        #expect(
            chart.analyzed == [
                AnalyzedSpan(startMs: 2_000, endMs: 26_000, gen: ChartGenerator.version, cfg: GeneratorConfig.version)
            ])
        #expect(chart.sweep == old.sweep)
        #expect(chart.density.base == old.density.base + added.enabledNotes.count)
        #expect(
            chart.density.base == old.notes.enabledNotes.count { $0.source == .auto } + added.enabledNotes.count)
    }

    @Test func misalignedNewBeatsContinueTheOldGrid() throws {
        let old = try generate(2_000, 16_000)
        let chart = try extend(
            old, TimeSpan(16_000, 26_000), slice(16_000, 26_000, shiftBeatsMs: 60), 2_000, 26_000)
        Fixtures.assertPlayable(chart, 2_000, 26_000)
        #expect(isEven(chart.timing.beats))
        #expect(chart.timing.beats.last! >= 26_000 + 3 * beat)
    }

    @Test func wideningTheStartKeepsTheOldNotes() throws {
        let old = try generate(10_000, 20_000)
        #expect(
            ChartGenerator.missingSpans(old, rangeStartMs: 4_000, rangeEndMs: 20_000) == [TimeSpan(4_000, 10_000)])
        let chart = try extend(old, TimeSpan(4_000, 10_000), slice(4_000, 10_000), 4_000, 20_000)
        Fixtures.assertPlayable(chart, 4_000, 20_000)
        #expect(old.notes.allSatisfy { chart.notes.contains($0) })
        #expect(added(chart, old).allSatisfy { (4_000..<10_000).contains($0.t) })
        #expect(isEven(chart.timing.beats))
        #expect(chart.timing.beats.first == 4_000 - 4 * beat)
        #expect(chart.timing.bars.allSatisfy { chart.timing.beats[$0] % 2_000 == 0 })
        #expect(chart.analyzed.count == 1)
        #expect(chart.sweep == old.sweep)
    }

    @Test func manualNotesNearTheSeamStayAndBlockNewOnes() throws {
        let manual = Note.tap(TapNote(t: 15_900, x: 0.5, source: .manual))
        var old = try generate(2_000, 16_000)
        old.notes = (old.notes.filter { $0.t < 15_000 } + [manual]).sortedInNoteOrder()
        let chart = try extend(old, TimeSpan(16_000, 26_000), slice(16_000, 26_000), 2_000, 26_000)
        #expect(chart.notes.contains(manual))
        #expect(!chart.notes.contains { $0.source == .auto && (16_000...16_400).contains($0.t) })
    }

    @Test func newPartFollowsTheCurrentSlider() throws {
        let old = DensityAdjuster.apply(try generate(2_000, 16_000), value: 0.5)
        let chart = try extend(old, TimeSpan(16_000, 26_000), slice(16_000, 26_000), 2_000, 26_000)
        let newBase = chart.density.base - old.density.base
        #expect(added(chart, old).enabledNotes.count == (0.5 * Double(newBase)).roundToInt())
        #expect(chart.density.value == 0.5)
        Fixtures.assertPlayable(chart, 2_000, 26_000)
    }

    @Test func gapsAreComputedFromTheAnalyzedSpans() async throws {
        let chart = try generate(10_000, 20_000)
        #expect(ChartGenerator.missingSpans(chart, rangeStartMs: 12_000, rangeEndMs: 18_000) == [])
        #expect(
            ChartGenerator.missingSpans(chart, rangeStartMs: 5_000, rangeEndMs: 25_000)
                == [TimeSpan(5_000, 10_000), TimeSpan(20_000, 25_000)])
        await #expect(processExitsWith: .failure) {
            let song = Self.makeSong()
            let chart = try ChartGenerator.generate(song, rangeStartMs: 10_000, rangeEndMs: 20_000).chart
            _ = try? ChartGenerator.extend(
                chart, span: TimeSpan(15_000, 25_000), input: song, rangeStartMs: 10_000, rangeEndMs: 25_000)
        }
    }
}
