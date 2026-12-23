import Foundation
import RubatoCore

enum Role {
    case melody
    case drum
    case other
    case hihat

    var score: Double {
        switch self {
        case .melody: 1.0
        case .drum: 0.8
        case .other: 0.4
        case .hihat: 0.3
        }
    }
}

struct Candidate {
    let t: Int64
    let kind: NoteKind
    let role: Role
    let strength: Double
    let enabledByRule: Bool
    let durationMs: Int64
    let pointTimes: [Int64]
    let midis: [Int]?
    let pairKey: Int
    var raw = 0.0

    init(
        _ t: Int64, _ kind: NoteKind, _ role: Role, _ strength: Double, _ enabledByRule: Bool,
        durationMs: Int64 = 0, pointTimes: [Int64] = [], midis: [Int]? = nil, pairKey: Int = -1
    ) {
        self.t = t
        self.kind = kind
        self.role = role
        self.strength = strength
        self.enabledByRule = enabledByRule
        self.durationMs = durationMs
        self.pointTimes = pointTimes
        self.midis = midis
        self.pairKey = pairKey
    }

    var endMs: Int64 {
        switch kind {
        case .hold: t + durationMs
        case .line: pointTimes[pointTimes.count - 1]
        case .tap: t
        }
    }

    func asTap() -> Candidate { asTap(at: t, midi: midis?.first) }

    func asTap(at time: Int64, midi: Int?) -> Candidate {
        var tap = Candidate(time, .tap, role, strength, enabledByRule, midis: midi.map { [$0] })
        tap.raw = raw
        return tap
    }

    func toTaps() -> [Candidate] {
        ([t] + pointTimes).enumerated().map { i, time in
            asTap(at: time, midi: midis.flatMap { i < $0.count ? $0[i] : nil })
        }
    }

    func truncated(_ count: Int) -> Candidate {
        var shorter = Candidate(
            t, kind, role, strength, enabledByRule,
            pointTimes: Array(pointTimes.prefix(count - 1)), midis: midis.map { Array($0.prefix(count)) })
        shorter.raw = raw
        return shorter
    }
}

struct SongGrid {
    let timing: Timing
    let index: BeatIndex
    let barTimes: Set<Int64>
    private let gridSnapMs: Int64

    init(_ timing: Timing, _ gridSnapMs: Int64) {
        self.timing = timing
        self.gridSnapMs = gridSnapMs
        index = BeatIndex(timing.beats)
        barTimes = Set(timing.bars.map { timing.beats[$0] })
    }

    func beatLength(_ t: Int64) -> Double { index.beatLengthAt(Double(t)) }

    func snapIfNear(_ t: Int64) -> Int64 {
        let snapped = index.snap(t, division: 4)
        return abs(snapped - t) <= gridSnapMs ? snapped : t
    }

    func isOnGrid(_ t: Int64) -> Bool { index.distanceToGrid(t, division: 4) <= Double(gridSnapMs) }

    func beatScore(_ t: Int64) -> Double {
        let position = index.position(Double(t))
        func near(_ p: Double) -> Bool { abs(index.timeAt(p) - Double(t)) <= Double(gridSnapMs) }
        let beat = Double(position.roundToLong())
        if near(beat) { return barTimes.contains(index.timeAt(beat).roundToLong()) ? 1.0 : 0.75 }
        if near(Double((position * 2).roundToLong()) / 2.0) { return 0.5 }
        if near(Double((position * 4).roundToLong()) / 4.0) || near(Double((position * 3).roundToLong()) / 3.0) {
            return 0.3
        }
        return 0.15
    }
}

final class ChartRules {
    private struct Tone {
        var start: Int64
        var end: Int64
        let midi: Int
        let amplitude: Float
    }

    private struct SongOnset {
        let t: Int64
        let band: OnsetBand
        let strength: Double
        let weakerShare: Double
    }

    private struct Sections {
        let starts: [Int64]
        let vocal: [Bool]

        func isVocal(_ t: Int64) -> Bool {
            if starts.isEmpty { return false }
            return vocal[max(ChartRules.upperBound(starts, t) - 1, 0)]
        }
    }

    private struct Slot {
        let onGrid: Bool
        var strength = [Double](repeating: -1.0, count: OnsetBand.allCases.count)
        var lowWeakerShare = 0.0
    }

    private let config: GeneratorConfig
    private let grid: SongGrid
    private let sweep: Sweep
    private(set) var pitchToX: ((Int) -> Double)?

    init(_ config: GeneratorConfig, _ grid: SongGrid, _ sweep: Sweep) {
        self.config = config
        self.grid = grid
        self.sweep = sweep
    }

    func candidates(_ input: AnalysisInput, _ spanStart: Int64, _ spanEnd: Int64) -> [Candidate] {
        let latest = spanEnd - (config.endMarginBeats * grid.beatLength(spanEnd)).roundToLong()
        let onsets = songOnsets(input)
        let melody = melody(input, fullOnsets: onsets.filter { $0.band == .full }.map(\.t))
        pitchToX = pitchMapping(melody)
        let vocal = sections(input, melody)
        var out: [Candidate] = []
        let inSpan = melody.filter { $0.start >= spanStart && $0.start <= latest }
        vocalCandidates(inSpan.filter { vocal.isVocal($0.start) }, latest, &out)
        instrumentalCandidates(inSpan.filter { !vocal.isVocal($0.start) }, latest, &out)
        onsetCandidates(onsets, vocal, spanStart, latest, &out)
        score(&out)
        return out
    }

    private func songOnsets(_ input: AnalysisInput) -> [SongOnset] {
        var result: [SongOnset] = []
        for band in OnsetBand.allCases {
            let inBand = input.onsets.filter { $0.band == band }
            if inBand.isEmpty { continue }
            let sorted = inBand.map { Double($0.strength) }.sorted()
            let reference = sorted[(Double(sorted.count - 1) * config.onsetReferencePercentile).toInt()]
            let kept = inBand.filter { Double($0.strength) >= reference * config.onsetMinRelativeStrength }
            let keptSorted = kept.map { Double($0.strength) }.sorted()
            for onset in kept {
                let strength = Double(onset.strength)
                result.append(
                    SongOnset(
                        t: input.audioStartMs + Int64(onset.timeMs), band: band,
                        strength: Self.rank(keptSorted, strength),
                        weakerShare: Self.weakerShare(keptSorted, strength)))
            }
        }
        return result.stableSorted { ($0.t, $0.band.ordinal) < ($1.t, $1.band.ordinal) }
    }

    private func melody(_ input: AnalysisInput, fullOnsets: [Int64]) -> [Tone] {
        let sorted = input.pitchNotes
            .filter { $0.midi >= config.melodyMinMidi && $0.midi <= config.melodyMaxMidi && $0.endMs > $0.startMs }
            .map {
                Tone(
                    start: input.audioStartMs + Int64($0.startMs), end: input.audioStartMs + Int64($0.endMs),
                    midi: $0.midi, amplitude: $0.amplitude)
            }
            .stableSorted { ($0.start, -$0.midi, $0.end) < ($1.start, -$1.midi, $1.end) }
        var line: [Tone] = []
        for tone in sorted {
            guard let last = line.last, tone.start < last.end else {
                line.append(tone)
                continue
            }
            if tone.midi > last.midi {
                line[line.count - 1].end = tone.start
                if tone.start - last.start < config.melodyMinNoteMs { line.removeLast() }
                line.append(tone)
            }
        }
        var corrected: [Tone] = []
        for tone in line {
            let start = grid.snapIfNear(Self.nearest(fullOnsets, tone.start, reach: config.onsetAlignMs) ?? tone.start)
            let end = grid.snapIfNear(tone.end)
            if end - start < config.melodyMinNoteMs { continue }
            if let previous = corrected.last {
                if start <= previous.start { continue }
                if previous.end > start { corrected[corrected.count - 1].end = start }
            }
            corrected.append(Tone(start: start, end: end, midi: tone.midi, amplitude: tone.amplitude))
        }
        return corrected
    }

    private func pitchMapping(_ melody: [Tone]) -> ((Int) -> Double)? {
        if melody.isEmpty { return nil }
        let midis = melody.map(\.midi).sorted()
        let low = midis[(Double(midis.count - 1) * 0.1).toInt()]
        let high = midis[(Double(midis.count - 1) * 0.9).toInt()]
        let p = config.placement
        return { midi in
            if high == low { return 0.5 }
            return p.pitchMinX
                + (p.pitchMaxX - p.pitchMinX) * min(max(Double(midi - low) / Double(high - low), 0.0), 1.0)
        }
    }

    private func sections(_ input: AnalysisInput, _ melody: [Tone]) -> Sections {
        let beats = grid.timing.beats
        var bounds: [Int64] = []
        let heads = grid.timing.bars.map { beats[$0] }
        if heads.first.map({ $0 > beats[0] }) ?? true { bounds.append(beats[0]) }
        bounds += heads
        let end = beats[beats.count - 1] + (beats[beats.count - 1] - beats[beats.count - 2])
        let voices = input.voiceSegments.filter(\.vocal).map {
            (input.audioStartMs + Int64($0.startMs), input.audioStartMs + Int64($0.endMs))
        }
        let tones = melody.map { ($0.start, $0.end) }
        var labels = bounds.indices.map { i -> Bool in
            let s = bounds[i]
            let e = i + 1 < bounds.count ? bounds[i + 1] : end
            let length = Double(e - s)
            let melodyCover = Self.overlap(tones, s, e)
            if melody.isEmpty { return false }
            if !input.voiceSegments.isEmpty {
                return Self.overlap(voices, s, e) >= config.vocalBarRatio * length && melodyCover > 0
            }
            return melodyCover >= config.melodyCoverageForVocal * length
        }
        Self.smooth(&labels, minRun: config.minSectionBars)
        return Sections(starts: bounds, vocal: labels)
    }

    private func vocalCandidates(_ tones: [Tone], _ latest: Int64, _ out: inout [Candidate]) {
        if tones.isEmpty { return }
        let midis = tones.map(\.midi).sorted()
        let amplitudes = tones.map { Double($0.amplitude) }.sorted()
        var i = 0
        while i < tones.count {
            var j = i + 1
            while j < tones.count && Double(tones[j].start - tones[j - 1].start) <= fastLimit(tones[j - 1].start) {
                j += 1
            }
            let run = Array(tones[i..<j])
            if run.count >= config.fastMinNotes {
                fastRun(run, amplitudes, &out)
            } else {
                for tone in run { out.append(single(tone, midis, amplitudes, latest)) }
            }
            i = j
        }
    }

    private func fastLimit(_ t: Int64) -> Double {
        max(config.fastIntervalBeats * grid.beatLength(t), Double(config.fastIntervalMs))
    }

    private func instrumentalCandidates(_ tones: [Tone], _ latest: Int64, _ out: inout [Candidate]) {
        if tones.isEmpty { return }
        let amplitudes = tones.map { Double($0.amplitude) }.sorted()
        var rest: [Tone] = []
        for tone in tones {
            let duration = min(tone.end, latest) - tone.start
            let beat = grid.beatLength(tone.start)
            if Double(duration) >= max(config.instrumentalHoldMinBeats * beat, Double(config.instrumentalHoldMinMs)) {
                out.append(
                    Candidate(
                        tone.start, .hold, .melody, Self.rank(amplitudes, Double(tone.amplitude)), true,
                        durationMs: duration, midis: [tone.midi]))
            } else {
                rest.append(tone)
            }
        }
        var i = 0
        while i < rest.count {
            var j = i + 1
            var direction = 0
            while j < rest.count {
                let previous = rest[j - 1]
                let next = rest[j]
                let step = next.midi - previous.midi
                let interval = max(
                    config.instrumentalRunIntervalBeats * grid.beatLength(previous.start),
                    Double(config.instrumentalRunIntervalMs))
                let fits =
                    Double(next.start - previous.start) <= interval
                    && next.start - previous.end <= config.instrumentalLegatoGapMs
                    && step != 0 && abs(step) <= config.instrumentalMaxStep
                    && (direction == 0 || (step > 0) == (direction > 0))
                if !fits { break }
                direction = step
                j += 1
            }
            if j - i >= config.instrumentalMinLineNotes {
                for sub in passes(rest[i..<j]) where sub.count >= config.instrumentalMinLineNotes {
                    out.append(lineCandidate(sub, amplitudes))
                }
            }
            i = j
        }
    }

    private func passes(_ tones: some Sequence<Tone>) -> [[Tone]] {
        tones.groupedInOrder { sweep.passIndex(Double($0.start)) }
    }

    private func lineCandidate(_ tones: [Tone], _ amplitudes: [Double]) -> Candidate {
        Candidate(
            tones[0].start, .line, .melody, Self.rank(amplitudes, Double(tones[0].amplitude)), true,
            pointTimes: tones.dropFirst().map(\.start), midis: tones.map(\.midi))
    }

    private func single(_ tone: Tone, _ midis: [Int], _ amplitudes: [Double], _ latest: Int64) -> Candidate {
        let strength = Self.rank(amplitudes, Double(tone.amplitude))
        let duration = min(tone.end, latest) - tone.start
        let beat = grid.beatLength(tone.start)
        let long = Double(duration) >= max(config.longNoteMinBeats * beat, Double(config.longNoteMinMs))
        let high =
            Self.fractionBelow(midis, tone.midi) >= config.highNotePercentile
            && Double(duration) >= max(config.highNoteMinBeats * beat, Double(config.highNoteMinMs))
        return long || high
            ? Candidate(tone.start, .hold, .melody, strength, true, durationMs: duration, midis: [tone.midi])
            : Candidate(tone.start, .tap, .melody, strength, true, midis: [tone.midi])
    }

    private func fastRun(_ run: [Tone], _ amplitudes: [Double], _ out: inout [Candidate]) {
        let minGap = 1000.0 / config.maxTapsPerSecond
        var lastPress = Int64.min / 2
        func tap(_ tone: Tone, _ out: inout [Candidate]) {
            let keep = Double(tone.start - lastPress) >= minGap
            if keep { lastPress = tone.start }
            out.append(
                Candidate(
                    tone.start, .tap, .melody, Self.rank(amplitudes, Double(tone.amplitude)), keep, midis: [tone.midi]))
        }
        for piece in legatoPieces(run) {
            if piece.count < config.minLineNotes {
                for tone in piece { tap(tone, &out) }
                continue
            }
            for sub in passes(piece) {
                if sub.count < 2 {
                    for tone in sub { tap(tone, &out) }
                    continue
                }
                out.append(lineCandidate(sub, amplitudes))
                lastPress = sub[sub.count - 1].start
            }
        }
    }

    private func legatoPieces(_ run: [Tone]) -> [[Tone]] {
        var pieces: [[Tone]] = []
        for tone in run {
            if let previous = pieces.last?.last, tone.start - previous.end <= config.legatoGapMs,
                abs(tone.midi - previous.midi) <= config.legatoMaxStep
            {
                pieces[pieces.count - 1].append(tone)
            } else {
                pieces.append([tone])
            }
        }
        return pieces
    }

    private func onsetCandidates(
        _ onsets: [SongOnset], _ sections: Sections, _ spanStart: Int64, _ latest: Int64, _ out: inout [Candidate]
    ) {
        var slots: [Int64: Slot] = [:]
        for onset in onsets {
            let snapped = grid.snapIfNear(onset.t)
            if snapped < spanStart || snapped > latest { continue }
            var slot = slots[snapped] ?? Slot(onGrid: grid.isOnGrid(snapped))
            slot.strength[onset.band.ordinal] = max(slot.strength[onset.band.ordinal], onset.strength)
            if onset.band == .low { slot.lowWeakerShare = max(slot.lowWeakerShare, onset.weakerShare) }
            slots[snapped] = slot
        }
        for head in grid.barTimes where head >= spanStart && head <= latest && !sections.isVocal(head) {
            if slots[head] == nil { slots[head] = Slot(onGrid: grid.isOnGrid(head)) }
        }
        let minGap = 1000.0 / config.maxTapsPerSecond
        var lastEnabled = Int64.min / 2
        var pairKey = 0
        for t in slots.keys.sorted() {
            let slot = slots[t]!
            let drum = max(slot.strength[OnsetBand.low.ordinal], slot.strength[OnsetBand.mid.ordinal])
            let high = slot.strength[OnsetBand.high.ordinal]
            let full = slot.strength[OnsetBand.full.ordinal]
            if sections.isVocal(t) {
                if drum >= 0 {
                    out.append(Candidate(t, .tap, .drum, drum, false))
                } else if high >= 0 {
                    out.append(Candidate(t, .tap, .hihat, high, false))
                } else {
                    out.append(Candidate(t, .tap, .other, max(full, 0.0), false))
                }
                continue
            }
            let isHead = grid.barTimes.contains(t)
            let candidate: Candidate
            if drum >= 0 {
                let onBeat =
                    slot.onGrid && grid.beatScore(t) >= 0.5 && Double(t - lastEnabled) >= minGap
                candidate = Candidate(t, .tap, .drum, drum, onBeat || isHead)
            } else if isHead {
                candidate = Candidate(t, .tap, .other, max(full, 0.0), true)
            } else if high >= 0 {
                candidate = Candidate(t, .tap, .hihat, high, false)
            } else {
                candidate = Candidate(t, .tap, .other, full, false)
            }
            if candidate.enabledByRule { lastEnabled = t }
            if isHead && candidate.enabledByRule && slot.lowWeakerShare >= config.pairStrongerThan {
                let paired = Candidate(t, .tap, candidate.role, candidate.strength, true, pairKey: pairKey)
                pairKey += 1
                out.append(paired)
                out.append(paired)
            } else {
                out.append(candidate)
            }
        }
    }

    private func score(_ candidates: inout [Candidate]) {
        let enabled = candidates.filter(\.enabledByRule).stableSorted(by: \.t)
        let times = enabled.map(\.t)
        var latestEnd: [Int64] = []
        for candidate in enabled { latestEnd.append(max(latestEnd.last ?? .min, candidate.endMs)) }
        for i in candidates.indices {
            let candidate = candidates[i]
            let before = Self.lowerBound(times, candidate.t) - 1
            let phrase =
                before < 0
                || Double(candidate.t - latestEnd[before]) >= config.phraseGapBeats * grid.beatLength(candidate.t)
            candidates[i].raw =
                config.weightBeat * grid.beatScore(candidate.t) + config.weightStrength * candidate.strength
                + config.weightRole * candidate.role.score + config.weightPhrase * (phrase ? 1.0 : 0.0)
        }
    }

    private static func smooth(_ labels: inout [Bool], minRun: Int) {
        var i = 0
        while i < labels.count {
            var j = i
            while j < labels.count && labels[j] == labels[i] { j += 1 }
            if j - i < minRun && j - i < labels.count {
                let fill = i > 0 ? labels[i - 1] : labels[j]
                for k in i..<j { labels[k] = fill }
            }
            i = j
        }
    }

    private static func overlap(_ spans: [(Int64, Int64)], _ start: Int64, _ end: Int64) -> Double {
        Double(spans.reduce(Int64(0)) { $0 + max(0, min(end, $1.1) - max(start, $1.0)) })
    }

    private static func rank(_ sorted: [Double], _ value: Double) -> Double {
        if sorted.isEmpty { return 0.0 }
        let below = countBelow(sorted, value, inclusive: false)
        let atOrBelow = countBelow(sorted, value, inclusive: true)
        return (Double(below) + 0.5 * Double(atOrBelow - below)) / Double(sorted.count)
    }

    private static func weakerShare(_ sorted: [Double], _ value: Double) -> Double {
        sorted.isEmpty ? 0.0 : Double(countBelow(sorted, value, inclusive: false)) / Double(sorted.count)
    }

    private static func countBelow(_ sorted: [Double], _ value: Double, inclusive: Bool) -> Int {
        partitionPoint(sorted) { $0 < value || (inclusive && $0 == value) }
    }

    private static func fractionBelow(_ sorted: [Int], _ midi: Int) -> Double {
        Double(sorted.count { $0 < midi }) / Double(sorted.count)
    }

    private static func nearest(_ sorted: [Int64], _ t: Int64, reach: Int64) -> Int64? {
        let i = lowerBound(sorted, t)
        var best: Int64?
        for j in [i - 1, i] where j >= 0 && j < sorted.count {
            let d = abs(sorted[j] - t)
            if d <= reach && best.map({ d < abs($0 - t) }) ?? true { best = sorted[j] }
        }
        return best
    }

    private static func lowerBound(_ sorted: [Int64], _ t: Int64) -> Int { partitionPoint(sorted) { $0 < t } }

    private static func upperBound(_ sorted: [Int64], _ t: Int64) -> Int { partitionPoint(sorted) { $0 <= t } }

    private static func partitionPoint<T>(_ sorted: [T], _ isBefore: (T) -> Bool) -> Int {
        var low = 0
        var high = sorted.count
        while low < high {
            let mid = (low + high) / 2
            if isBefore(sorted[mid]) { low = mid + 1 } else { high = mid }
        }
        return low
    }
}
