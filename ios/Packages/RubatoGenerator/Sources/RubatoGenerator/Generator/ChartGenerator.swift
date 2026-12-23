import RubatoCore

public struct AnalysisInput: Equatable, Sendable {
    public var onsets: [Onset]
    public var beats: BeatGrid
    public var pitchNotes: [PitchNote]
    public var voiceSegments: [VoiceSegment]
    public var audioStartMs: Int64

    public init(
        onsets: [Onset], beats: BeatGrid, pitchNotes: [PitchNote] = [], voiceSegments: [VoiceSegment] = [],
        audioStartMs: Int64 = 0
    ) {
        self.onsets = onsets
        self.beats = beats
        self.pitchNotes = pitchNotes
        self.voiceSegments = voiceSegments
        self.audioStartMs = audioStartMs
    }

    public static func of(
        _ signal: SignalAnalysis, pitchNotes: [PitchNote] = [], voiceSegments: [VoiceSegment] = [],
        audioStartMs: Int64 = 0
    ) -> AnalysisInput {
        AnalysisInput(
            onsets: signal.onsets.onsets, beats: signal.beats, pitchNotes: pitchNotes, voiceSegments: voiceSegments,
            audioStartMs: audioStartMs)
    }
}

public struct GeneratedChart: Equatable, Sendable {
    public var chart: Chart
    public var difficulty: Int

    public init(chart: Chart, difficulty: Int) {
        self.chart = chart
        self.difficulty = difficulty
    }
}

public struct TimeSpan: Equatable, Hashable, Sendable {
    public var startMs: Int64
    public var endMs: Int64

    public init(_ startMs: Int64, _ endMs: Int64) {
        self.startMs = startMs
        self.endMs = endMs
    }
}

public struct NoRhythmException: Error, Equatable, Sendable {
    public let message: String

    public init(_ message: String) { self.message = message }
}

public struct IllegalStateException: Error, Equatable, Sendable {
    public let message: String

    public init(_ message: String) { self.message = message }
}

public enum ChartGenerator {
    public static let version = "1.2.0"

    public static func generate(
        _ input: AnalysisInput, rangeStartMs: Int64, rangeEndMs: Int64, config: GeneratorConfig = GeneratorConfig()
    ) throws -> GeneratedChart {
        precondition(rangeStartMs >= 0 && rangeEndMs > rangeStartMs, "range needs 0 <= start < end")
        let timing = try timingFor(input, rangeStartMs, rangeEndMs, pad: config.seamPadBeats)
        let sweep = sweepFor(input.beats.bpm, timing, rangeStartMs)
        let grid = SongGrid(timing, config.gridSnapMs)
        var placer = Placer(NotePlacement(sweep), config.placement)
        let span = generateSpan(input, grid, sweep, &placer, rangeStartMs, rangeEndMs, existing: [], config)
        let chart = Chart(
            geometryVersion: Geometry.version,
            timing: timing,
            sweep: sweep,
            density: Density(value: 1.0, base: span.base),
            analyzed: [AnalyzedSpan(startMs: rangeStartMs, endMs: rangeEndMs, gen: version, cfg: GeneratorConfig.version)],
            notes: span.notes.sortedInNoteOrder())
        let result = try finish(chart, rangeStartMs, rangeEndMs)
        let playable = chart.playableNotes(rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs)
        if ChartStats.maxSimultaneous(playable) > ChartStats.maxSimultaneousAuto {
            throw IllegalStateException("too many simultaneous auto notes")
        }
        return result
    }

    public static func missingSpans(_ chart: Chart, rangeStartMs: Int64, rangeEndMs: Int64) -> [TimeSpan] {
        var result: [TimeSpan] = []
        var cursor = rangeStartMs
        for span in chart.analyzed.stableSorted(by: \.startMs) {
            if span.endMs <= cursor { continue }
            if span.startMs >= rangeEndMs { break }
            if span.startMs > cursor { result.append(TimeSpan(cursor, span.startMs)) }
            cursor = max(cursor, span.endMs)
        }
        if cursor < rangeEndMs { result.append(TimeSpan(cursor, rangeEndMs)) }
        return result
    }

    public static func extend(
        _ chart: Chart, span: TimeSpan, input: AnalysisInput, rangeStartMs: Int64, rangeEndMs: Int64,
        config: GeneratorConfig = GeneratorConfig()
    ) throws -> GeneratedChart {
        precondition(span.endMs > span.startMs, "span needs start < end")
        precondition(
            !chart.analyzed.contains { $0.startMs < span.endMs && span.startMs < $0.endMs },
            "span overlaps analyzed spans")
        let timing = try Seam.mergeTiming(chart, span, input, config)
        let grid = SongGrid(timing, config.gridSnapMs)
        var placer = Placer(NotePlacement(chart.sweep), config.placement)
        for note in chart.notes where note.enabled { placer.add(note) }
        let generated = generateSpan(
            input, grid, chart.sweep, &placer, span.startMs, span.endMs, existing: chart.notes, config)
        let value = chart.density.value
        let newNotes =
            value == 1.0
            ? generated.notes
            : DensityAdjuster.select(
                chart.sweep, grid.index, fixed: chart.notes.filter(\.enabled), adjustable: generated.notes,
                base: generated.base, value: value, config)
        var extended = chart
        extended.timing = timing
        extended.density = Density(value: value, base: chart.density.base + generated.base)
        extended.analyzed = mergeSpans(
            chart.analyzed + [
                AnalyzedSpan(startMs: span.startMs, endMs: span.endMs, gen: version, cfg: GeneratorConfig.version)
            ])
        extended.notes = (chart.notes + newNotes).sortedInNoteOrder()
        return try finish(extended, rangeStartMs, rangeEndMs)
    }

    private static func generateSpan(
        _ input: AnalysisInput, _ grid: SongGrid, _ sweep: Sweep, _ placer: inout Placer,
        _ spanStart: Int64, _ spanEnd: Int64, existing: [Note], _ config: GeneratorConfig
    ) -> (notes: [Note], base: Int) {
        let rules = ChartRules(config, grid, sweep)
        let candidates = rules.candidates(input, spanStart, spanEnd).filter { candidate in
            let reach = config.seamExcludeBeats * grid.beatLength(candidate.t)
            return !existing.contains {
                Double(candidate.t) >= Double($0.t) - reach && Double(candidate.t) <= Double($0.endMs) + reach
            }
        }
        let specs = SpecFactory(pitchToX: rules.pitchToX, config: config.placement)
        var state = SpanState(placer: placer, specs: specs, minGap: 1000.0 / config.maxTapsPerSecond)

        for group in groupByTime(candidates.filter(\.enabledByRule)) {
            let isPair =
                group.count == 2 && group.allSatisfy { $0.kind == .tap }
                && group[0].pairKey >= 0 && group[0].pairKey == group[1].pairKey
            if isPair,
                let placedPair = state.placer.bestPair(
                    specs.of(group[0], enabledImportance(group[0])), specs.of(group[1], enabledImportance(group[1])))
            {
                state.accept(placedPair.0, group[0])
                state.accept(placedPair.1, group[1])
            } else {
                for candidate in group.stableSorted(precedes: { $0.raw > $1.raw }) { state.place(candidate) }
            }
        }

        let base = state.enabled.count
        let pool = selectPool(
            candidates.filter { !$0.enabledByRule } + state.demoted, taken: state.enabled + existing, base: base, grid,
            config)
        let poolNotes = pool.map { candidate -> Note in
            let spec = specs.of(candidate, poolImportance(candidate))
            if let fitted = state.placer.best(spec) {
                state.placer.add(fitted, lastPitch: candidate.midis?.last)
                return fitted.withEnabled(false)
            }
            return (state.placer.best(spec, requireFit: false) ?? spec.build(0.5)).withEnabled(false)
        }
        placer = state.placer
        return (state.enabled + poolNotes, base)
    }

    private struct SpanState {
        var placer: Placer
        let specs: SpecFactory
        let minGap: Double
        var enabled: [Note] = []
        var demoted: [Candidate] = []

        mutating func accept(_ note: Note, _ candidate: Candidate) {
            placer.add(note, lastPitch: candidate.midis?.last)
            enabled.append(note)
        }

        mutating func placeTaps(_ taps: [Candidate]) {
            var last = Int64.min / 2
            for tap in taps {
                if Double(tap.t - last) >= minGap,
                    let note = placer.best(specs.of(tap, ChartGenerator.enabledImportance(tap)))
                {
                    accept(note, tap)
                    last = tap.t
                } else {
                    demoted.append(tap)
                }
            }
        }

        mutating func place(_ candidate: Candidate) {
            switch candidate.kind {
            case .tap:
                placeTaps([candidate])
            case .hold:
                if let note = placer.best(specs.of(candidate, ChartGenerator.enabledImportance(candidate))) {
                    accept(note, candidate)
                } else {
                    placeTaps([candidate.asTap()])
                }
            case .line:
                let total = candidate.pointTimes.count + 1
                for count in stride(from: total, through: 2, by: -1) {
                    let shortened = count == total ? candidate : candidate.truncated(count)
                    guard let note = placer.best(specs.of(shortened, ChartGenerator.enabledImportance(candidate)))
                    else { continue }
                    accept(note, shortened)
                    placeTaps(Array(candidate.toTaps().dropFirst(count)))
                    return
                }
                placeTaps(candidate.toTaps())
            }
        }
    }

    private static func selectPool(
        _ candidates: [Candidate], taken: [Note], base: Int, _ grid: SongGrid, _ config: GeneratorConfig
    ) -> [Candidate] {
        let limit = (config.poolRatio * Double(base)).roundToInt()
        var chosen: [Candidate] = []
        let ordered = candidates.map { $0.kind == .tap ? $0 : $0.asTap() }
            .stableSorted { $0.raw != $1.raw ? $0.raw > $1.raw : $0.t < $1.t }
        for candidate in ordered {
            if chosen.count >= limit { break }
            let gap = config.poolMinGapBeats * grid.beatLength(candidate.t)
            let t = Double(candidate.t)
            if taken.contains(where: { t > Double($0.t) - gap && t < Double($0.endMs) + gap }) { continue }
            if chosen.contains(where: { Double(abs($0.t - candidate.t)) < gap }) { continue }
            chosen.append(candidate)
        }
        return chosen.stableSorted(by: \.t)
    }

    private static func finish(_ chart: Chart, _ rangeStartMs: Int64, _ rangeEndMs: Int64) throws -> GeneratedChart {
        try ChartValidator.requireValid(chart)
        let playable = chart.playableNotes(rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs)
        if playable.isEmpty { throw NoRhythmException("no note in range \(rangeStartMs)..\(rangeEndMs)") }
        let problems = ChartValidator.rangeProblems(chart, rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs)
        if !problems.isEmpty { throw IllegalStateException(problems.joined(separator: "; ")) }
        return GeneratedChart(
            chart: chart, difficulty: Difficulty.of(playable, rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs))
    }

    private static func timingFor(
        _ input: AnalysisInput, _ fromMs: Int64, _ toMs: Int64, pad: Int
    ) throws -> Timing {
        let (times, barTimes) = songBeats(input)
        if times.count < 2 || !(input.beats.bpm > 0) { throw NoRhythmException("no beat") }
        guard let first = times.firstIndex(where: { $0 >= fromMs }), let last = times.lastIndex(where: { $0 < toMs }),
            last >= first
        else { throw NoRhythmException("no beat in range \(fromMs)..\(toMs)") }
        let from = max(0, first - pad)
        let to = min(times.count - 1, last + pad)
        if to - from < 1 { throw NoRhythmException("only one beat in range \(fromMs)..\(toMs)") }
        let beats = Array(times[from...to])
        var bars = beats.indices.filter { barTimes.contains(beats[$0]) }
        if bars.isEmpty { bars = Array(stride(from: 0, to: beats.count, by: 4)) }
        return Timing(bpm: max(round1(input.beats.bpm), 0.1), variable: input.beats.variable, beats: beats, bars: bars)
    }

    private static func sweepFor(_ bpm: Double, _ timing: Timing, _ rangeStartMs: Int64) -> Sweep {
        let origin =
            timing.bars.map { timing.beats[$0] }.first { $0 >= rangeStartMs }
            ?? timing.beats.first { $0 >= rangeStartMs }
            ?? rangeStartMs
        return JudgeLine.sweepFor(
            bpm: bpm, beatsPerPass: JudgeLine.chooseBeatsPerPass(bpm: bpm), originMs: origin)
    }

    private static func groupByTime(_ candidates: [Candidate]) -> [[Candidate]] {
        var groups: [[Candidate]] = []
        for candidate in candidates.stableSorted(precedes: { $0.t != $1.t ? $0.t < $1.t : $0.raw > $1.raw }) {
            if let first = groups.last?.first, candidate.t - first.t <= ChartStats.simultaneousWindowMs {
                groups[groups.count - 1].append(candidate)
            } else {
                groups.append([candidate])
            }
        }
        return groups
    }

    private static func mergeSpans(_ spans: [AnalyzedSpan]) -> [AnalyzedSpan] {
        var result: [AnalyzedSpan] = []
        for span in spans.stableSorted(by: \.startMs) {
            if let last = result.last, last.endMs == span.startMs, last.gen == span.gen, last.cfg == span.cfg {
                result[result.count - 1].endMs = span.endMs
            } else {
                result.append(span)
            }
        }
        return result
    }

    fileprivate static func enabledImportance(_ candidate: Candidate) -> Double {
        round3(0.5 + 0.5 * min(max(candidate.raw, 0.0), 1.0))
    }

    private static func poolImportance(_ candidate: Candidate) -> Double {
        round3(0.499 * min(max(candidate.raw, 0.0), 1.0))
    }
}

func songBeats(_ input: AnalysisInput) -> (times: [Int64], bars: Set<Int64>) {
    let raw = input.beats.beatTimesSec.map { input.audioStartMs + ($0 * 1000.0).roundToLong() }
    let bars = Set(input.beats.downbeatIndices.filter { raw.indices.contains($0) }.map { raw[$0] })
    var times: [Int64] = []
    for t in raw where times.last.map({ t > $0 }) ?? true { times.append(t) }
    return (times, bars)
}

struct SpecFactory {
    let pitchToX: ((Int) -> Double)?
    let config: PlacementConfig

    func of(_ candidate: Candidate, _ importance: Double) -> NoteSpec {
        let midis = candidate.midis
        var targets: [Double]?
        if let midis, let pitchToX { targets = midis.map(pitchToX) }
        var shapes: [[Double]] = []
        if candidate.kind == .line {
            let head = midis?.first ?? 0
            shapes = config.lineSlopes.map { slope in
                candidate.pointTimes.indices.map { i in
                    let midi = midis.flatMap { i + 1 < $0.count ? $0[i + 1] : nil } ?? head
                    return slope * Double(midi - head)
                }
            }
        }
        return NoteSpec(
            candidate.t, candidate.kind, importance, durationMs: candidate.durationMs,
            pointTimes: candidate.pointTimes, lineShapes: shapes, targetX: targets,
            pitch: midis?.first, lastPitch: midis?.last)
    }
}
