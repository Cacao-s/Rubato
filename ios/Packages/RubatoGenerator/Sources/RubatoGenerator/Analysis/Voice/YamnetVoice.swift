import RubatoCore

public enum YamnetVoice {
    public static let sampleRate = 16_000
    public static let windowSamples = 15_600
    public static let classCount = 521

    /// Singing 24, Choir 25, Child singing 29, Synthetic singing 30, Rapping 31, Humming 32, Vocal music 249.
    public static let vocalClasses = [24, 25, 29, 30, 31, 32, 249]

    public static func resample(_ audio: [Float]) -> [Float] {
        Resampler(fromRate: AnalysisAudio.sampleRate, toRate: sampleRate).process(audio)
    }

    public static func windowCount(_ length: Int, hop: Int = windowSamples) -> Int {
        precondition(hop > 0)
        return length <= 0 ? 0 : (length + hop - 1) / hop
    }

    public static func fillWindow(_ audio: [Float], index: Int, dest: inout [Float], hop: Int = windowSamples) {
        precondition(dest.count == windowSamples, "window must be \(windowSamples) samples: \(dest.count)")
        let start = index * hop
        for i in dest.indices { dest[i] = 0 }
        let count = min(audio.count, start + windowSamples) - start
        if count > 0 { dest.replaceSubrange(0..<count, with: audio[start..<start + count]) }
    }

    public static func vocalScore(_ scores: [Float]) -> Float {
        precondition(scores.count == classCount, "scores must have \(classCount) classes: \(scores.count)")
        var best: Float = 0
        for c in vocalClasses { best = max(best, scores[c]) }
        return best
    }

    public static func windowStartMs(_ index: Int, hop: Int = windowSamples) -> Int {
        (Double(index * hop) * 1000.0 / Double(sampleRate)).roundToInt()
    }
}
