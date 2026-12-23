public struct SignalAnalysis: Sendable {
    public let audio: [Float]
    public let onsets: OnsetAnalysis
    public let beats: BeatGrid

    public init(audio: [Float], onsets: OnsetAnalysis, beats: BeatGrid) {
        self.audio = audio
        self.onsets = onsets
        self.beats = beats
    }

    public var sampleRate: Int { AnalysisAudio.sampleRate }
}

public struct SignalAnalyzer: Sendable {
    private let superFlux: SuperFlux
    private let beatTracker: BeatTracker

    public init(superFlux: SuperFlux = SuperFlux(), beatTracker: BeatTracker = BeatTracker()) {
        self.superFlux = superFlux
        self.beatTracker = beatTracker
    }

    public func analyze(_ pcm: [Int16], channels: Int, sampleRate: Int) -> SignalAnalysis {
        analyze(AnalysisAudio.fromPcm16(pcm, channels: channels, sampleRate: sampleRate))
    }

    public func analyze(_ pcm: UnsafeBufferPointer<Int16>, channels: Int, sampleRate: Int) -> SignalAnalysis {
        analyze(AnalysisAudio.fromPcm16(pcm, channels: channels, sampleRate: sampleRate))
    }

    public func analyze(_ audio: [Float]) -> SignalAnalysis {
        let onsets = superFlux.analyze(audio, sampleRate: AnalysisAudio.sampleRate)
        return SignalAnalysis(audio: audio, onsets: onsets, beats: beatTracker.track(onsets))
    }
}
