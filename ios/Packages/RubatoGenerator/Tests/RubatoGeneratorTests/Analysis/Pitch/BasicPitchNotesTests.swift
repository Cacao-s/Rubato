import Accelerate
import RubatoCore
import Testing

@testable import RubatoGenerator

@Suite(.timeLimit(.minutes(3)))
struct BasicPitchNotesTests {
    private let a4 = 69 - 21

    private struct Matrix {
        let n: Int
        var frames: [Float]
        var onsets: [Float]

        init(_ n: Int) {
            self.n = n
            frames = [Float](repeating: 0, count: n * 88)
            onsets = frames
        }

        mutating func frame(_ from: Int, _ to: Int, _ bin: Int, _ v: Float) {
            for t in from..<to { frames[t * 88 + bin] = v }
        }

        mutating func onset(_ t: Int, _ bin: Int, _ v: Float) { onsets[t * 88 + bin] = v }
    }

    private func events(_ m: Matrix, _ params: BasicPitchParams) -> [NoteEvent] {
        BasicPitchNotes.noteEvents(m.frames, m.onsets, m.n, params)
    }

    private func event(_ start: Int, _ end: Int, _ midi: Int, _ amplitude: Float) -> NoteEvent {
        NoteEvent(startFrame: start, endFrame: end, midi: midi, amplitude: amplitude)
    }

    private let onsetOnly = BasicPitchParams(inferOnsets: false, melodiaTrick: false)

    @Test func onsetStartsNoteThatEndsWhereEnergyDrops() throws {
        var m = Matrix(60)
        m.frame(10, 40, a4, 0.8)
        m.onset(10, a4, 0.9)
        #expect(events(m, onsetOnly) == [event(10, 40, 69, 0.8)])

        let notes = BasicPitchNotes.toNotes(
            NoteActivations(frameCount: m.n, frames: m.frames, onsets: m.onsets), params: onsetOnly)
        try #require(notes.count == 1)
        #expect(notes[0].startMs == 116)
        #expect(notes[0].endMs == 464)
        #expect(notes[0].midi == 69)
        #expect(abs(notes[0].amplitude - 0.8) <= 1e-6)
    }

    @Test func onsetBelowThresholdOrNotAPeakIsIgnored() {
        var m = Matrix(60)
        m.frame(10, 40, a4, 0.8)
        m.onset(10, a4, 0.49)
        #expect(events(m, onsetOnly).isEmpty)

        var flat = Matrix(60)
        flat.frame(10, 40, a4, 0.8)
        flat.onset(10, a4, 0.9)
        flat.onset(11, a4, 0.9)
        #expect(events(flat, onsetOnly).isEmpty)
    }

    @Test func notesMustBeLongerThanMinimum() {
        var short = Matrix(60)
        short.frame(10, 21, a4, 0.8)
        short.onset(10, a4, 0.9)
        #expect(events(short, onsetOnly).isEmpty)

        var ok = Matrix(60)
        ok.frame(10, 22, a4, 0.8)
        ok.onset(10, a4, 0.9)
        #expect(events(ok, onsetOnly) == [event(10, 22, 69, 0.8)])
    }

    @Test func energyToleranceBridgesShortDips() throws {
        var bridged = Matrix(80)
        bridged.frame(10, 30, a4, 0.8)
        bridged.frame(40, 55, a4, 0.8)
        bridged.onset(10, a4, 0.9)
        let e1 = events(bridged, onsetOnly)
        try #require(e1.count == 1)
        #expect(e1[0].startFrame == 10)
        #expect(e1[0].endFrame == 55)
        #expect(abs(e1[0].amplitude - (20 * 0.8 + 15 * 0.8) / 45) <= 1e-6)

        var split = Matrix(80)
        split.frame(10, 30, a4, 0.8)
        split.frame(41, 55, a4, 0.8)
        split.onset(10, a4, 0.9)
        #expect(events(split, onsetOnly) == [event(10, 30, 69, 0.8)])
    }

    @Test func noteRunningToTheEndStopsBeforeLastFrame() {
        var m = Matrix(40)
        m.frame(10, 40, a4, 0.8)
        m.onset(10, a4, 0.9)
        #expect(events(m, onsetOnly) == [event(10, 39, 69, 0.8)])
    }

    @Test func usedEnergyClearsNeighbourSemitones() {
        var m = Matrix(80)
        m.frame(10, 40, a4, 0.8)
        m.frame(10, 40, a4 + 1, 0.6)
        m.frame(10, 40, a4 - 1, 0.6)
        m.onset(10, a4, 0.9)
        #expect(events(m, BasicPitchParams(inferOnsets: false, melodiaTrick: true)) == [event(10, 40, 69, 0.8)])
    }

    @Test func laterOnsetsAreProcessedFirst() {
        var m = Matrix(100)
        m.frame(10, 70, a4, 0.8)
        m.onset(10, a4, 0.9)
        m.onset(40, a4, 0.9)
        #expect(events(m, onsetOnly) == [event(40, 70, 69, 0.8), event(10, 40, 69, 0.8)])
    }

    @Test func frequencyRangeIsInclusiveOnBothEnds() {
        func noteAt(_ midi: Int, _ params: BasicPitchParams) -> [NoteEvent] {
            var m = Matrix(60)
            m.frame(10, 40, midi - 21, 0.8)
            m.onset(10, midi - 21, 0.9)
            return events(m, params)
        }
        let voice = BasicPitchParams(inferOnsets: false, melodiaTrick: false, minMidi: 40, maxMidi: 84)
        #expect(noteAt(40, voice).count == 1)
        #expect(noteAt(84, voice).count == 1)
        #expect(noteAt(39, voice).isEmpty)
        #expect(noteAt(85, voice).isEmpty)
        let open = BasicPitchParams(inferOnsets: false, melodiaTrick: false, minMidi: nil, maxMidi: nil)
        #expect(noteAt(90, open).count == 1)
        #expect(noteAt(90, onsetOnly).isEmpty)
    }

    @Test func inferredOnsetsFromFrameJumps() {
        var m = Matrix(100)
        m.frame(5, 25, a4, 0.8)
        m.onset(5, a4, 0.9)
        m.frame(50, 80, a4 + 5, 0.8)
        #expect(events(m, onsetOnly) == [event(5, 25, 69, 0.8)])
        #expect(
            events(m, BasicPitchParams(inferOnsets: true, melodiaTrick: false))
                == [event(50, 80, 74, 0.8), event(5, 25, 69, 0.8)])
    }

    @Test func inferredOnsetsScaleToZeroWithoutModelOnsets() {
        var m = Matrix(60)
        m.frame(10, 40, a4, 0.8)
        #expect(events(m, BasicPitchParams(inferOnsets: true, melodiaTrick: false)).isEmpty)
    }

    @Test func melodiaTrickRecoversNotesWithoutOnsets() throws {
        var m = Matrix(100)
        m.frame(20, 50, a4, 0.6)
        m.frame(30, 31, a4, 0.7)
        let events = events(m, BasicPitchParams(inferOnsets: false, melodiaTrick: true))
        try #require(events.count == 1)
        #expect(events[0].startFrame == 20)
        #expect(events[0].endFrame == 49)
        #expect(events[0].midi == 69)
        #expect(abs(events[0].amplitude - (28 * 0.6 + 0.7) / 29) <= 1e-6)
    }

    @Test func melodiaTrickTakesLoudestFirstAndSkipsShortOnes() {
        var m = Matrix(120)
        m.frame(10, 40, a4, 0.5)
        m.frame(60, 100, a4 + 7, 0.9)
        m.frame(105, 112, a4 - 3, 0.95)
        #expect(
            events(m, BasicPitchParams(inferOnsets: false, melodiaTrick: true))
                == [event(60, 99, 76, 0.9), event(10, 39, 69, 0.5)])
    }

    @Test func emptyAndTinyInputs() {
        #expect(BasicPitchNotes.noteEvents([], [], 0, BasicPitchParams()).isEmpty)
        var m = Matrix(2)
        m.frame(0, 2, a4, 0.9)
        m.onset(0, a4, 0.9)
        #expect(events(m, BasicPitchParams()).isEmpty)
    }

    @Test func inputArraysAreNotModified() {
        var m = Matrix(80)
        m.frame(10, 40, 10, 0.8)
        m.frame(10, 40, a4, 0.8)
        m.onset(10, a4, 0.9)
        let frames = m.frames
        let onsets = m.onsets
        _ = events(m, BasicPitchParams())
        #expect(frames == m.frames)
        #expect(onsets == m.onsets)
    }

    @Test func toNotesSortsByStartThenPitch() {
        var m = Matrix(100)
        m.frame(50, 80, a4, 0.8)
        m.onset(50, a4, 0.9)
        m.frame(10, 40, a4 + 4, 0.8)
        m.onset(10, a4 + 4, 0.9)
        m.frame(10, 40, a4 - 4, 0.8)
        m.onset(10, a4 - 4, 0.9)
        let notes = BasicPitchNotes.toNotes(
            NoteActivations(frameCount: m.n, frames: m.frames, onsets: m.onsets), params: onsetOnly)
        #expect(notes.map(\.midi) == [65, 73, 69])
        #expect(zip(notes, notes.dropFirst()).allSatisfy { $0.startMs <= $1.startMs })
    }

    @Test func heapMatchesFullScanReference() {
        let configs = [
            BasicPitchParams(),
            BasicPitchParams(minMidi: nil, maxMidi: nil),
            BasicPitchParams(inferOnsets: false),
            BasicPitchParams(onsetThreshold: 0.3, frameThreshold: 0.2, minNoteFrames: 3, energyTolerance: 4),
        ]
        var total = 0
        for seed in 1...30 {
            let n = 50 + seed * 13
            let (frames, onsets) = randomOutput(n, KotlinRandom(seed))
            for params in configs {
                let actual = BasicPitchNotes.noteEvents(frames, onsets, n, params)
                #expect(actual == referenceEvents(frames, onsets, n, params), "seed \(seed) \(params)")
                total += actual.count
            }
        }
        #expect(total > 500, "too few notes to be a useful comparison")
    }

    private func randomOutput(_ n: Int, _ r: KotlinRandom) -> ([Float], [Float]) {
        let bins = 88
        var frames = [Float](repeating: 0, count: n * bins)
        var onsets = frames
        for _ in 0..<n * 2 {
            let f = r.nextInt(bins)
            let start = r.nextInt(n)
            let len = 1 + r.nextInt(40)
            let level = 0.2 + r.nextFloat() * 0.8
            for t in start..<min(n, start + len) {
                let v = level * (0.7 + 0.3 * r.nextFloat())
                frames[t * bins + f] = max(frames[t * bins + f], v)
            }
            if r.nextFloat() < 0.6 { onsets[start * bins + f] = max(onsets[start * bins + f], level) }
        }
        for i in frames.indices {
            if r.nextFloat() < 0.05 { frames[i] = max(frames[i], r.nextFloat() * 0.5) }
            if r.nextFloat() < 0.02 { onsets[i] = max(onsets[i], r.nextFloat() * 0.7) }
            frames[i] = Float((frames[i] * 20).roundToInt()) / 20
            onsets[i] = Float((onsets[i] * 20).roundToInt()) / 20
        }
        return (frames, onsets)
    }

    /// Literal translation of basic-pitch `note_creation.py`, scanning the whole table each round.
    private func referenceEvents(
        _ noteProbs: [Float], _ onsetProbs: [Float], _ n: Int, _ p: BasicPitchParams
    ) -> [NoteEvent] {
        let b = 88
        var frames = noteProbs.map(Double.init)
        var onsets = onsetProbs.map(Double.init)
        let lo = p.minMidi.map { $0 - 21 } ?? 0
        let hi = p.maxMidi.map { $0 - 21 + 1 } ?? b
        for t in 0..<n {
            for f in 0..<b where f < lo || f >= hi {
                frames[t * b + f] = 0
                onsets[t * b + f] = 0
            }
        }
        if p.inferOnsets {
            var diff = [Double](repeating: 0, count: frames.count)
            for t in 2..<n {
                for f in 0..<b {
                    let cur = frames[t * b + f]
                    diff[t * b + f] = max(0, min(cur - frames[(t - 1) * b + f], cur - frames[(t - 2) * b + f]))
                }
            }
            let maxOnset = onsets.max() ?? 0
            let maxDiff = diff.max() ?? 0
            onsets = onsets.indices.map { max(onsets[$0], maxDiff > 0 ? maxOnset * diff[$0] / maxDiff : 0) }
        }
        var peaks: [(Int, Int)] = []
        for t in 1..<n - 1 {
            for f in 0..<b {
                let v = onsets[t * b + f]
                if v > onsets[(t - 1) * b + f] && v > onsets[(t + 1) * b + f] && v >= p.onsetThreshold {
                    peaks.append((t, f))
                }
            }
        }
        var remaining = frames
        var out: [NoteEvent] = []
        func clear(_ t: Int, _ f: Int) {
            remaining[t * b + f] = 0
            if f < 87 { remaining[t * b + f + 1] = 0 }
            if f > 0 { remaining[t * b + f - 1] = 0 }
        }
        func mean(_ from: Int, _ to: Int, _ f: Int) -> Float {
            var s = 0.0
            for t in from..<to { s += Double(noteProbs[t * b + f]) }
            return Float(s / Double(to - from))
        }
        for (start, f) in peaks.reversed() {
            var i = start + 1
            var k = 0
            while i < n - 1 && k < p.energyTolerance {
                k = remaining[i * b + f] < p.frameThreshold ? k + 1 : 0
                i += 1
            }
            i -= k
            if i - start <= p.minNoteFrames { continue }
            for t in start..<i { clear(t, f) }
            out.append(event(start, i, f + 21, mean(start, i, f)))
        }
        while p.melodiaTrick {
            var top = 0.0
            var index: vDSP_Length = 0
            vDSP_maxviD(remaining, 1, &top, &index, vDSP_Length(remaining.count))
            let best = Int(index)
            if top <= p.frameThreshold { break }
            let iMid = best / b
            let f = best % b
            remaining[best] = 0
            var i = iMid + 1
            var k = 0
            while i < n - 1 && k < p.energyTolerance {
                k = remaining[i * b + f] < p.frameThreshold ? k + 1 : 0
                clear(i, f)
                i += 1
            }
            let iEnd = i - 1 - k
            i = iMid - 1
            k = 0
            while i > 0 && k < p.energyTolerance {
                k = remaining[i * b + f] < p.frameThreshold ? k + 1 : 0
                clear(i, f)
                i -= 1
            }
            let iStart = i + 1 + k
            if iEnd - iStart <= p.minNoteFrames { continue }
            out.append(event(iStart, iEnd, f + 21, mean(iStart, iEnd, f)))
        }
        return out
    }
}
