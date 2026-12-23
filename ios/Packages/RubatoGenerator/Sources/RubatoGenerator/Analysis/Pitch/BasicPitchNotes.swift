import RubatoCore

private let noteBins = BasicPitchFrames.noteBins
private let midiOffset = BasicPitchFrames.midiOffset

public struct BasicPitchParams: Equatable, Sendable {
    public var onsetThreshold: Double
    public var frameThreshold: Double
    public var minNoteFrames: Int
    public var energyTolerance: Int
    public var inferOnsets: Bool
    public var melodiaTrick: Bool
    public var minMidi: Int?
    public var maxMidi: Int?

    public init(
        onsetThreshold: Double = 0.5, frameThreshold: Double = 0.3, minNoteFrames: Int = 11,
        energyTolerance: Int = 11, inferOnsets: Bool = true, melodiaTrick: Bool = true,
        minMidi: Int? = 40, maxMidi: Int? = 84
    ) {
        precondition(onsetThreshold > 0, "onsetThreshold must be > 0: \(onsetThreshold)")
        precondition(frameThreshold >= 0, "frameThreshold must be >= 0: \(frameThreshold)")
        precondition(minNoteFrames >= 0 && energyTolerance >= 1)
        self.onsetThreshold = onsetThreshold
        self.frameThreshold = frameThreshold
        self.minNoteFrames = minNoteFrames
        self.energyTolerance = energyTolerance
        self.inferOnsets = inferOnsets
        self.melodiaTrick = melodiaTrick
        self.minMidi = minMidi
        self.maxMidi = maxMidi
    }
}

struct NoteEvent: Equatable, Sendable {
    var startFrame: Int
    var endFrame: Int
    var midi: Int
    var amplitude: Float
}

public enum BasicPitchNotes {
    public static func toNotes(
        _ activations: NoteActivations, params: BasicPitchParams = BasicPitchParams()
    ) -> [PitchNote] {
        noteEvents(activations.frames, activations.onsets, activations.frameCount, params)
            .map {
                PitchNote(
                    startMs: (BasicPitchFrames.frameTimeSec($0.startFrame) * 1000.0).roundToInt(),
                    endMs: (BasicPitchFrames.frameTimeSec($0.endFrame) * 1000.0).roundToInt(),
                    midi: $0.midi, amplitude: $0.amplitude)
            }
            .stableSorted { ($0.startMs, $0.midi, $0.endMs) < ($1.startMs, $1.midi, $1.endMs) }
    }

    static func noteEvents(
        _ noteProbs: [Float], _ onsetProbs: [Float], _ nFrames: Int, _ params: BasicPitchParams
    ) -> [NoteEvent] {
        precondition(noteProbs.count == nFrames * noteBins && onsetProbs.count == noteProbs.count)
        var frames = noteProbs
        var onsetsF = onsetProbs
        constrainFrequency(&onsetsF, &frames, params.minMidi, params.maxMidi)
        let onsets = params.inferOnsets ? inferredOnsets(onsetsF, frames, nFrames) : onsetsF.map(Double.init)

        let thresh = params.frameThreshold
        let tol = params.energyTolerance
        let minLen = params.minNoteFrames
        var remaining = frames
        var events: [NoteEvent] = []

        for start in stride(from: nFrames - 2, through: 1, by: -1) {
            for f in stride(from: noteBins - 1, through: 0, by: -1) {
                let v = onsets[start * noteBins + f]
                if v < params.onsetThreshold { continue }
                if !(v > onsets[(start - 1) * noteBins + f] && v > onsets[(start + 1) * noteBins + f]) { continue }

                var i = start + 1
                var k = 0
                while i < nFrames - 1 && k < tol {
                    k = Double(remaining[i * noteBins + f]) < thresh ? k + 1 : 0
                    i += 1
                }
                i -= k
                if i - start <= minLen { continue }

                for t in start..<i { clearCell(&remaining, t, f) }
                events.append(
                    NoteEvent(startFrame: start, endFrame: i, midi: f + midiOffset, amplitude: mean(frames, start, i, f)))
            }
        }

        if params.melodiaTrick { melodia(frames, &remaining, nFrames, params, &events) }
        return events
    }

    private static func constrainFrequency(
        _ onsets: inout [Float], _ frames: inout [Float], _ minMidi: Int?, _ maxMidi: Int?
    ) {
        let lo = minMidi.map { min(max($0 - midiOffset, 0), noteBins) } ?? 0
        let hi = maxMidi.map { min(max($0 - midiOffset + 1, 0), noteBins) } ?? noteBins
        if lo == 0 && hi == noteBins { return }
        for t in 0..<frames.count / noteBins {
            let row = t * noteBins
            for f in 0..<noteBins where f < lo || f >= hi {
                frames[row + f] = 0
                onsets[row + f] = 0
            }
        }
    }

    private static func inferredOnsets(_ onsets: [Float], _ frames: [Float], _ nFrames: Int) -> [Double] {
        var diff = [Double](repeating: 0, count: frames.count)
        var maxDiff = 0.0
        for t in 2..<max(2, nFrames) {
            let row = t * noteBins
            for f in 0..<noteBins {
                let cur = Double(frames[row + f])
                let d1 = cur - Double(frames[row - noteBins + f])
                let d2 = cur - Double(frames[row - 2 * noteBins + f])
                let d = max(0.0, min(d1, d2))
                diff[row + f] = d
                if d > maxDiff { maxDiff = d }
            }
        }
        var maxOnset = -Float.infinity
        for v in onsets where v > maxOnset { maxOnset = v }
        return onsets.indices.map {
            let scaled = maxDiff > 0 ? Double(maxOnset) * diff[$0] / maxDiff : 0.0
            return max(Double(onsets[$0]), scaled)
        }
    }

    private static func melodia(
        _ frames: [Float], _ remaining: inout [Float], _ nFrames: Int, _ params: BasicPitchParams,
        _ events: inout [NoteEvent]
    ) {
        let thresh = params.frameThreshold
        let tol = params.energyTolerance
        let minLen = params.minNoteFrames
        var heap = CellHeap(remaining, keys: frames, thresh: thresh)
        while let idx = heap.poll() {
            if remaining[idx] == 0 { continue }
            let iMid = idx / noteBins
            let f = idx % noteBins
            remaining[idx] = 0

            var i = iMid + 1
            var k = 0
            while i < nFrames - 1 && k < tol {
                k = Double(remaining[i * noteBins + f]) < thresh ? k + 1 : 0
                clearCell(&remaining, i, f)
                i += 1
            }
            let iEnd = i - 1 - k

            i = iMid - 1
            k = 0
            while i > 0 && k < tol {
                k = Double(remaining[i * noteBins + f]) < thresh ? k + 1 : 0
                clearCell(&remaining, i, f)
                i -= 1
            }
            let iStart = i + 1 + k

            if iEnd - iStart <= minLen { continue }
            events.append(
                NoteEvent(
                    startFrame: iStart, endFrame: iEnd, midi: f + midiOffset, amplitude: mean(frames, iStart, iEnd, f)))
        }
    }

    private static func clearCell(_ remaining: inout [Float], _ t: Int, _ f: Int) {
        let row = t * noteBins
        remaining[row + f] = 0
        if f < noteBins - 1 { remaining[row + f + 1] = 0 }
        if f > 0 { remaining[row + f - 1] = 0 }
    }

    private static func mean(_ frames: [Float], _ from: Int, _ to: Int, _ f: Int) -> Float {
        var sum = 0.0
        for t in from..<to { sum += Double(frames[t * noteBins + f]) }
        return Float(sum / Double(to - from))
    }

    private struct CellHeap {
        private let keys: [Float]
        private var heap: [Int]

        init(_ remaining: [Float], keys: [Float], thresh: Double) {
            self.keys = keys
            heap = remaining.indices.filter { Double(remaining[$0]) > thresh }
            for i in stride(from: heap.count / 2 - 1, through: 0, by: -1) { siftDown(i) }
        }

        mutating func poll() -> Int? {
            guard let top = heap.first else { return nil }
            let last = heap.removeLast()
            if !heap.isEmpty {
                heap[0] = last
                siftDown(0)
            }
            return top
        }

        private func before(_ a: Int, _ b: Int) -> Bool {
            let va = keys[a]
            let vb = keys[b]
            return va > vb || (va == vb && a < b)
        }

        private mutating func siftDown(_ start: Int) {
            var i = start
            let item = heap[i]
            while true {
                let l = 2 * i + 1
                if l >= heap.count { break }
                let r = l + 1
                let c = r < heap.count && before(heap[r], heap[l]) ? r : l
                if !before(heap[c], item) { break }
                heap[i] = heap[c]
                i = c
            }
            heap[i] = item
        }
    }
}
