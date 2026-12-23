import RubatoCore
import Testing

@testable import RubatoGenerator

@Suite(.timeLimit(.minutes(5)))
struct ChartGeneratorTests {
    private let start: Int64 = 2_000
    private let end: Int64 = 30_000
    private let beat = Fixtures.beat

    private func plainMelody(skip: (Int64) -> Bool = { _ in false }) -> [PitchNote] {
        Fixtures.beats(start, end - 1).filter { !skip($0) }.enumerated().map {
            Fixtures.note($1, 300, [60, 62, 64, 62][$0 % 4])
        }
    }

    private func sung(_ melody: [PitchNote]) -> AnalysisInput {
        AnalysisInput(
            onsets: Fixtures.onsetsFor(melody), beats: Fixtures.grid(), pitchNotes: melody,
            voiceSegments: [Fixtures.vocal(0, 40_000)])
    }

    private func generate(_ input: AnalysisInput) throws -> GeneratedChart {
        let result = try ChartGenerator.generate(input, rangeStartMs: start, rangeEndMs: end)
        Fixtures.assertPlayable(result.chart, start, end)
        return result
    }

    private func at(_ result: GeneratedChart, _ t: Int64) throws -> Note {
        let found = result.chart.notes.enabledNotes.filter { $0.t == t }
        try #require(found.count == 1, "note at \(t)")
        return found[0]
    }

    @Test func normalSungNotesBecomeTaps() throws {
        let enabled = try generate(sung(plainMelody())).chart.notes.enabledNotes
        #expect(enabled.allSatisfy { $0.asTap != nil && $0.source == .auto })
        #expect(enabled.map(\.t) == Fixtures.beats(start, 29_500))
    }

    @Test func longOrHighNotesBecomeHolds() throws {
        let special: Set<Int64> = [6_000, 6_500, 7_000, 10_000, 14_000]
        let melody =
            plainMelody { special.contains($0) } + [
                Fixtures.note(6_000, 1_200, 62),
                Fixtures.note(10_000, 300, 72),
                Fixtures.note(14_000, 200, 72),
            ]
        let result = try generate(sung(melody))
        #expect(try at(result, 6_000).asHold?.durationMs == 1_200)
        #expect(try at(result, 10_000).asHold?.durationMs == 300)
        #expect(try at(result, 14_000).asTap != nil)
        #expect(try at(result, start).asTap != nil)
        #expect(result.chart.notes.enabledNotes.count { $0.asHold != nil } == 2)
    }

    @Test func fastLegatoSingingBecomesALine() throws {
        let run = (0..<6).map { Fixtures.note(16_500 + Int64($0) * 125, 115, [60, 62, 64, 65, 64, 62][$0]) }
        let result = try generate(sung(plainMelody { (16_500...17_000).contains($0) } + run))
        let line = try #require(try at(result, 16_500).asLine)
        #expect(line.points.map(\.t) == [16_625, 16_750, 16_875, 17_000, 17_125])
        #expect(result.chart.notes.enabledNotes.lines.count == 1)
    }

    @Test func linesAreNeverFlat() throws {
        let run = (0..<6).map { Fixtures.note(16_500 + Int64($0) * 125, 115, 55 + 5 * ($0 % 2) + $0 / 2) }
        let result = try generate(sung(plainMelody { (16_500...17_000).contains($0) } + run))
        let lines = result.chart.notes.enabledNotes.lines
        #expect(!lines.isEmpty)
        for line in lines { #expect(line.firstFlatSegment(result.chart.sweep) == -1) }
    }

    @Test func fastDetachedSingingBecomesDenseTaps() throws {
        let times = (0..<6).map { 20_500 + Int64($0) * 125 }
        let run = times.map { Fixtures.note($0, 60, 67) }
        let result = try generate(sung(plainMelody { (20_500...21_000).contains($0) } + run))
        for t in times { #expect(try at(result, t).asTap != nil) }
        #expect(result.chart.notes.enabledNotes.lines.isEmpty)
    }

    @Test func denseTapsAreCappedAtEightPerSecond() throws {
        let times = (0..<8).map { 20_500 + Int64($0) * 100 }
        let run = times.map { Fixtures.note($0, 40, 67) }
        let result = try generate(sung(plainMelody { (20_500...21_500).contains($0) } + run))
        let taps = result.chart.notes.enabledNotes.within(20_500, 21_200).map(\.t)
        #expect(zip(taps, taps.dropFirst()).allSatisfy { $1 - $0 >= 125 })
        #expect(result.chart.notes.contains { !$0.enabled && times.contains($0.t) })
    }

    @Test func linesAreSplitAtTheTurningPoint() throws {
        let run = (0..<6).map { Fixtures.note(21_625 + Int64($0) * 125, 115, 60 + $0) }
        let result = try generate(sung(plainMelody { (21_500...22_000).contains($0) } + run))
        let lines = result.chart.notes.enabledNotes.lines
        #expect(lines.map(\.t) == [21_625, 22_000])
        let sweep = result.chart.sweep
        for line in lines {
            let pass = sweep.passIndex(Double(line.t))
            #expect(line.points.allSatisfy { sweep.passIndex(Double($0.t)) == pass })
        }
    }

    @Test func sectionsWithoutVoiceFollowTheDrums() throws {
        let result = try generate(
            AnalysisInput(
                onsets: Fixtures.drums(0, 40_000), beats: Fixtures.grid(), pitchNotes: plainMelody(),
                voiceSegments: [Fixtures.vocal(0, 40_000, vocal: false)]))
        let enabled = result.chart.notes.enabledNotes
        #expect(enabled.allSatisfy { $0.asTap != nil })
        #expect(enabled.map(\.t) == Fixtures.beats(start, 29_500))
        let pool = result.chart.notes.filter { !$0.enabled }
        #expect(!pool.isEmpty)
        #expect(pool.count <= result.chart.density.base)
        #expect(pool.allSatisfy { $0.t % beat == 250 })
        #expect(pool.map { $0.importance! }.max()! < enabled.map { $0.importance! }.min()!)
        #expect(result.chart.density.base == enabled.count)
    }

    @Test func strongDownbeatsGetAPairAtMostTwoAtOnce() throws {
        let result = try generate(
            AnalysisInput(onsets: Fixtures.drums(0, 40_000, strongHeads: true), beats: Fixtures.grid()))
        let enabled = result.chart.notes.enabledNotes
        #expect(ChartStats.maxSimultaneous(enabled) == 2)
        let heads = Fixtures.beats(start, 29_500, by: 4 * beat)
        for head in heads {
            let pair = enabled.filter { $0.t == head }
            try #require(pair.count == 2, "head \(head)")
            #expect(abs(pair[0].x + pair[1].x - 1.0) <= 1e-9)
        }
        let others = enabled.filter { !heads.contains($0.t) }.map(\.t)
        #expect(Set(others).count == others.count)
    }

    @Test func whiteNoiseOnsetsAreFilteredByRelativeStrength() throws {
        let noiseTimes = Set((0..<160).map { 62 + Int64($0) * 250 })
        let noise = noiseTimes.sorted().flatMap { t in OnsetBand.allCases.map { Fixtures.onset(t, $0, 0.3) } }
        let input = AnalysisInput(onsets: Fixtures.drums(0, 40_000) + noise, beats: Fixtures.grid())
        let chart = try generate(input).chart
        #expect(!chart.notes.contains { noiseTimes.contains($0.t) })
        #expect(chart.notes.enabledNotes.map(\.t) == Fixtures.beats(start, 29_500))

        func candidateTimes(_ config: GeneratorConfig) -> [Int64] {
            ChartRules(config, SongGrid(chart.timing, config.gridSnapMs), chart.sweep)
                .candidates(input, start, end).map(\.t)
        }
        #expect(!candidateTimes(GeneratorConfig()).contains { noiseTimes.contains($0) })
        #expect(candidateTimes(GeneratorConfig(onsetMinRelativeStrength: 0.0)).contains { noiseTimes.contains($0) })
    }

    @Test func withoutModelsOnlyOnsetsAndBeatsAreUsed() throws {
        let result = try generate(AnalysisInput(onsets: Fixtures.drums(0, 40_000), beats: Fixtures.grid()))
        let enabled = result.chart.notes.enabledNotes
        #expect(enabled.allSatisfy { $0.asTap != nil })
        #expect(enabled.map(\.t) == Fixtures.beats(start, 29_500))
    }

    @Test func withoutVoiceModelTheMelodyDecidesWhereTheVoiceIs() throws {
        let melody = Fixtures.beats(start, 15_999).enumerated().map { Fixtures.note($1 + 250, 300, 60 + $0 % 5) }
        let input = AnalysisInput(
            onsets: Fixtures.drums(0, 40_000) + Fixtures.onsetsFor(melody), beats: Fixtures.grid(), pitchNotes: melody)
        let enabled = try generate(input).chart.notes.enabledNotes
        #expect(enabled.filter { $0.t < 16_000 }.map(\.t) == melody.map { Int64($0.startMs) })
        #expect(enabled.filter { $0.t >= 18_000 }.allSatisfy { $0.t % beat == 0 })
        #expect(enabled.contains { $0.t >= 18_000 })
    }

    @Test func noBeatsMeansNoRhythm() {
        #expect(throws: NoRhythmException.self) {
            try ChartGenerator.generate(
                AnalysisInput(onsets: [], beats: .empty), rangeStartMs: start, rangeEndMs: end)
        }
    }

    @Test func chartCarriesGridSweepDensityAndAnalyzedSpan() throws {
        let result = try generate(sung(plainMelody()))
        let chart = result.chart
        #expect(chart.geometryVersion == Geometry.version)
        #expect(chart.timing.bpm == 120.0)
        #expect(chart.timing.beats.first == start - 4 * beat)
        #expect(chart.timing.beats.last == 29_500 + 4 * beat)
        #expect(chart.timing.bars.allSatisfy { chart.timing.beats[$0] % 2_000 == 0 })
        #expect(chart.sweep.periodMs == 2_000)
        #expect(chart.sweep.originMs == 2_000)
        #expect(chart.density.value == 1.0)
        #expect(
            chart.analyzed == [
                AnalyzedSpan(startMs: start, endMs: end, gen: ChartGenerator.version, cfg: GeneratorConfig.version)
            ])
        #expect(chart.notes.filter { $0.source == .auto }.allSatisfy { (0.0...1.0).contains($0.importance!) })
        let playable = chart.playableNotes(rangeStartMs: start, rangeEndMs: end)
        #expect(result.difficulty == Difficulty.of(playable, rangeStartMs: start, rangeEndMs: end))
        #expect(try ChartJson.decode(ChartJson.encode(chart)) == chart)
    }

    @Test(arguments: 0..<12)
    func randomSongsAlwaysKeepEdgeOverlapAndSimultaneousRules(seed: Int) throws {
        let result = try ChartGenerator.generate(randomSong(KotlinRandom(seed)), rangeStartMs: start, rangeEndMs: end)
        Fixtures.assertPlayable(result.chart, start, end)
        let placement = NotePlacement(result.chart.sweep)
        #expect(result.chart.notes.allSatisfy { placement.inBounds($0) })
        for value in [0.5, 0.8, 1.5, 2.0] {
            Fixtures.assertPlayable(DensityAdjuster.apply(result.chart, value: value), start, end)
        }
    }

    private func randomSong(_ random: KotlinRandom) -> AnalysisInput {
        var melody: [PitchNote] = []
        var t: Int64 = 0
        while t < 40_000 {
            if random.nextInt(5) == 0 {
                for _ in 0..<4 + random.nextInt(5) {
                    melody.append(Fixtures.note(t, 80 + Int64(random.nextInt(50)), 55 + random.nextInt(12)))
                    t += 125
                }
            } else {
                let length = 150 + Int64(random.nextInt(1_500))
                melody.append(Fixtures.note(t, length, 50 + random.nextInt(30), random.nextFloat()))
                t += length + Int64(random.nextInt(400))
            }
            t = (t / 125) * 125 + Int64(random.nextInt(3)) * 10
        }
        let voices = (0..<5).map {
            Fixtures.vocal(Int64($0) * 8_000, Int64($0) * 8_000 + 8_000, vocal: $0 % 2 == 0)
        }
        return AnalysisInput(
            onsets: Fixtures.drums(0, 40_000, strongHeads: true) + Fixtures.onsetsFor(melody),
            beats: Fixtures.grid(), pitchNotes: melody, voiceSegments: voices)
    }

    @Test func noModelFallbackIsDeterministic() throws {
        let input = AnalysisInput(onsets: Fixtures.drums(0, 40_000, strongHeads: true), beats: Fixtures.grid())
        let first = try ChartGenerator.generate(input, rangeStartMs: start, rangeEndMs: end)
        let second = try ChartGenerator.generate(input, rangeStartMs: start, rangeEndMs: end)
        #expect(first == second)
        #expect(!first.chart.notes.isEmpty)
    }
}
