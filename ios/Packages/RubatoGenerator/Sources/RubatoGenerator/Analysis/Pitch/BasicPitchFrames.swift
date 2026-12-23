public enum BasicPitchFrames {
    public static let sampleRate = 22_050
    public static let fftHop = 256
    public static let windowSamples = sampleRate * 2 - fftHop
    public static let framesPerWindow = (sampleRate / fftHop) * 2
    public static let overlapFrames = 30
    public static let overlapSamples = overlapFrames * fftHop
    public static let hopSamples = windowSamples - overlapSamples
    public static let leadPadding = overlapSamples / 2
    public static let trimFrames = overlapFrames / 2
    public static let keptFramesPerWindow = framesPerWindow - overlapFrames
    public static let noteBins = 88
    public static let midiOffset = 21

    public static func windowCount(_ audioLength: Int) -> Int {
        if audioLength <= 0 { return 0 }
        return (audioLength + leadPadding + hopSamples - 1) / hopSamples
    }

    public static func fillWindow(_ audio: [Float], index: Int, dest: inout [Float]) {
        precondition(dest.count == windowSamples, "window must be \(windowSamples) samples: \(dest.count)")
        let start = index * hopSamples - leadPadding
        for i in dest.indices { dest[i] = 0 }
        let from = max(0, start)
        let to = min(audio.count, start + windowSamples)
        if to > from { dest.replaceSubrange(from - start..<to - start, with: audio[from..<to]) }
    }

    public static func frameCount(_ audioLength: Int) -> Int {
        if audioLength <= 0 { return 0 }
        return (Double(audioLength) / Double(hopSamples) * Double(keptFramesPerWindow)).toInt()
    }

    public static func frameTimeSec(_ frame: Int) -> Double {
        let w = frame / keptFramesPerWindow
        let j = frame % keptFramesPerWindow
        let sample = w * hopSamples + (j + trimFrames) * fftHop - leadPadding
        return Double(sample) / Double(sampleRate)
    }
}

public struct NoteActivations: Sendable {
    public let frameCount: Int
    public let frames: [Float]
    public let onsets: [Float]

    public init(frameCount: Int, frames: [Float], onsets: [Float]) {
        precondition(
            frames.count == frameCount * BasicPitchFrames.noteBins, "frames size \(frames.count) != \(frameCount) × 88")
        precondition(onsets.count == frames.count, "onsets size \(onsets.count) != \(frames.count)")
        self.frameCount = frameCount
        self.frames = frames
        self.onsets = onsets
    }
}

public struct BasicPitchStitcher: Sendable {
    public let frameCount: Int
    public let windowCount: Int
    private var frames: [Float]
    private var onsets: [Float]

    public init(audioLength: Int) {
        frameCount = BasicPitchFrames.frameCount(audioLength)
        windowCount = BasicPitchFrames.windowCount(audioLength)
        frames = [Float](repeating: 0, count: frameCount * BasicPitchFrames.noteBins)
        onsets = frames
    }

    public mutating func put(window: Int, note: [Float], onset: [Float]) {
        let bins = BasicPitchFrames.noteBins
        let size = BasicPitchFrames.framesPerWindow * bins
        precondition(
            note.count == size && onset.count == size, "window output must be 172 × 88: \(note.count), \(onset.count)")
        let first = window * BasicPitchFrames.keptFramesPerWindow
        let count = min(BasicPitchFrames.keptFramesPerWindow, frameCount - first)
        if count <= 0 { return }
        let source = BasicPitchFrames.trimFrames * bins..<(BasicPitchFrames.trimFrames + count) * bins
        let target = first * bins..<(first + count) * bins
        frames.replaceSubrange(target, with: note[source])
        onsets.replaceSubrange(target, with: onset[source])
    }

    public func result() -> NoteActivations {
        NoteActivations(frameCount: frameCount, frames: frames, onsets: onsets)
    }
}
