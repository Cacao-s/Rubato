import RubatoCore
import Testing

@testable import RubatoGenerator

@Suite(.timeLimit(.minutes(5)))
struct InstrumentalMelodyTests {
    private let start: Int64 = 2_000
    private let end: Int64 = 30_000

    private let melody: [PitchNote] =
        [Fixtures.note(10_000, 1_500, 62)]
        + [60, 62, 64, 65].enumerated().map { Fixtures.note(18_000 + Int64($0) * 250, 230, $1) }
        + [60, 62, 64, 65, 67].enumerated().map { Fixtures.note(24_125 + Int64($0) * 125, 115, $1) }

    private var filler: [PitchNote] {
        Fixtures.beats(start, end - 1)
            .filter { t in !melody.contains { t >= Int64($0.startMs) - 500 && t <= Int64($0.endMs) } }
            .map { Fixtures.note($0, 300, 60) }
    }

    private func input(voice: Bool?, pitch: Bool = true) -> AnalysisInput {
        AnalysisInput(
            onsets: Fixtures.drums(0, 40_000), beats: Fixtures.grid(),
            pitchNotes: !pitch ? [] : voice == true ? melody + filler : melody,
            voiceSegments: voice.map { [Fixtures.vocal(0, 40_000, vocal: $0)] } ?? [])
    }

    private func generate(_ input: AnalysisInput) throws -> (notes: [Note], sweep: Sweep) {
        let chart = try ChartGenerator.generate(input, rangeStartMs: start, rangeEndMs: end).chart
        Fixtures.assertPlayable(chart, start, end)
        return (chart.notes.enabledNotes, chart.sweep)
    }

    @Test(arguments: [false, nil] as [Bool?])
    func noVoiceButMelodyGetsHoldsAndLines(voice: Bool?) throws {
        let (notes, sweep) = try generate(input(voice: voice))
        #expect(notes.within(10_000, 10_000).compactMap(\.asHold).map(\.durationMs) == [1_500])
        let slow = notes.within(18_000, 18_750).lines
        #expect(slow.map { $0.points.map(\.t) } == [[18_250, 18_500, 18_750]])
        let fast = notes.within(24_125, 24_625).lines
        #expect(fast.map { $0.points.map(\.t) } == [[24_250, 24_375, 24_500, 24_625]])
        for line in notes.lines { #expect(line.firstFlatSegment(sweep) == -1) }
    }

    @Test func drumsStillGiveTheTapsUnderTheMelody() throws {
        let withMelody = try generate(input(voice: false)).notes
        let drumsOnly = try generate(input(voice: false, pitch: false)).notes
        let beats = Fixtures.beats(start, 29_500)
        let taps = Set(withMelody.compactMap(\.asTap).map(\.t))
        #expect(Double(taps.count) >= Double(beats.count) * 0.8)
        #expect(withMelody.count > drumsOnly.count - 5)
    }

    @Test func noMelodyMeansOnlyTaps() throws {
        let notes = try generate(input(voice: false, pitch: false)).notes
        #expect(notes.allSatisfy { $0.asTap != nil })
        #expect(notes.map(\.t) == Fixtures.beats(start, 29_500))
        #expect(try generate(input(voice: nil, pitch: false)).notes.allSatisfy { $0.asTap != nil })
    }

    @Test func vocalSectionsKeepTheVocalRules() throws {
        let notes = try generate(input(voice: true)).notes
        #expect(notes.within(10_000, 10_000).compactMap(\.asHold).map(\.durationMs) == [1_500])
        #expect(notes.within(18_000, 18_750).lines.isEmpty)
        #expect(notes.within(18_000, 18_750).map(\.t) == [18_000, 18_250, 18_500, 18_750])
        #expect(!notes.within(24_125, 24_625).lines.isEmpty)
        let starts = Set((melody + filler).map { Int64($0.startMs) })
        #expect(notes.compactMap(\.asTap).allSatisfy { starts.contains($0.t) })
    }
}
