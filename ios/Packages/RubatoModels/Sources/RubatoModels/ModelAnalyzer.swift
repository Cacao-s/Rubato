import CoreML
import Foundation
import RubatoCore
import RubatoGenerator
import os

public struct ModelAnalysis: Sendable {
    public let notes: [PitchNote]
    public let voice: [VoiceSegment]
    public let problems: [String]
    public let timing: ModelTiming

    public init(notes: [PitchNote], voice: [VoiceSegment], problems: [String], timing: ModelTiming) {
        self.notes = notes
        self.voice = voice
        self.problems = problems
        self.timing = timing
    }
}

public struct ModelTiming: Sendable, Equatable {
    public let basicPitchMs: Int64
    public let postProcessMs: Int64
    public let yamnetMs: Int64
    public let basicPitchWindows: Int
    public let yamnetWindows: Int

    public init(basicPitchMs: Int64, postProcessMs: Int64, yamnetMs: Int64, basicPitchWindows: Int, yamnetWindows: Int) {
        self.basicPitchMs = basicPitchMs
        self.postProcessMs = postProcessMs
        self.yamnetMs = yamnetMs
        self.basicPitchWindows = basicPitchWindows
        self.yamnetWindows = yamnetWindows
    }
}

public struct ModelAnalyzer: Sendable {
    private static let logger = Logger(subsystem: "com.zeyanlin.rubato", category: "ModelAnalyzer")
    private static let pitchEnd: Float = 0.82
    private static let postEnd: Float = 0.86
    private static let resampleEnd: Float = 0.88

    private let computeUnits: MLComputeUnits
    private let pitchParams: BasicPitchParams
    private let voiceSmoothing: VoiceSmoothing
    private let basicPitchAsset: String
    private let yamnetAsset: String

    public init(
        computeUnits: MLComputeUnits = .cpuOnly,
        pitchParams: BasicPitchParams = BasicPitchParams(),
        voiceSmoothing: VoiceSmoothing = VoiceSmoothing()
    ) {
        self.init(
            computeUnits: computeUnits, pitchParams: pitchParams, voiceSmoothing: voiceSmoothing,
            basicPitchAsset: BasicPitchRunner.asset, yamnetAsset: YamnetRunner.asset)
    }

    init(
        computeUnits: MLComputeUnits = .cpuOnly,
        pitchParams: BasicPitchParams = BasicPitchParams(),
        voiceSmoothing: VoiceSmoothing = VoiceSmoothing(),
        basicPitchAsset: String,
        yamnetAsset: String
    ) {
        self.computeUnits = computeUnits
        self.pitchParams = pitchParams
        self.voiceSmoothing = voiceSmoothing
        self.basicPitchAsset = basicPitchAsset
        self.yamnetAsset = yamnetAsset
    }

    public func analyze(
        _ pcm: DecodedPcm,
        onProgress: (Float) -> Void = { _ in },
        isCancelled: () -> Bool = { false }
    ) throws -> ModelAnalysis {
        try analyze(
            AnalysisAudio.fromPcm16(pcm.samples, channels: DecodedPcm.channels, sampleRate: pcm.sampleRate),
            onProgress: onProgress,
            isCancelled: isCancelled)
    }

    public func analyze(
        _ audio: [Float],
        onProgress: (Float) -> Void = { _ in },
        isCancelled: () -> Bool = { false }
    ) throws -> ModelAnalysis {
        var problems: [String] = []
        let durationMs = Int(Int64(audio.count) * 1000 / Int64(AnalysisAudio.sampleRate))
        func checkCancelled() throws { if isCancelled() { throw CancellationError() } }
        onProgress(0)

        var windows = 0
        var start = DispatchTime.now()
        let activations = try attempt("Basic Pitch", &problems) {
            try BasicPitchRunner(asset: basicPitchAsset, computeUnits: computeUnits).run(audio) { done, total in
                windows = total
                onProgress(Self.pitchEnd * Float(done) / Float(total))
                try checkCancelled()
            }
        }
        let basicPitchMs = milliseconds(since: start)

        start = DispatchTime.now()
        let notes = activations.map { BasicPitchNotes.toNotes($0, params: pitchParams) } ?? []
        let postProcessMs = milliseconds(since: start)
        onProgress(Self.postEnd)
        try checkCancelled()

        var yamnetWindows = 0
        start = DispatchTime.now()
        let voice: [VoiceSegment] = try attempt("YAMNet", &problems) {
            let audio16k = YamnetVoice.resample(audio)
            onProgress(Self.resampleEnd)
            try checkCancelled()
            let scores = try YamnetRunner(asset: yamnetAsset, computeUnits: computeUnits).run(audio16k) { done, total in
                yamnetWindows = total
                onProgress(Self.resampleEnd + (1 - Self.resampleEnd) * Float(done) / Float(total))
                try checkCancelled()
            }
            let hopMs = Double(YamnetVoice.windowSamples) * 1000 / Double(YamnetVoice.sampleRate)
            return VoiceSmoother.segments(scores, hopMs: hopMs, durationMs: durationMs, params: voiceSmoothing)
        } ?? []
        let yamnetMs = milliseconds(since: start)
        onProgress(1)

        let timing = ModelTiming(
            basicPitchMs: basicPitchMs, postProcessMs: postProcessMs, yamnetMs: yamnetMs,
            basicPitchWindows: windows, yamnetWindows: yamnetWindows)
        Self.logger.info(
            "notes=\(notes.count) voice=\(voice.count) problems=\(problems.count) \(String(describing: timing), privacy: .public)")
        return ModelAnalysis(notes: notes, voice: voice, problems: problems, timing: timing)
    }

    private func attempt<T>(_ what: String, _ problems: inout [String], _ block: () throws -> T) throws -> T? {
        do {
            return try block()
        } catch let error as CancellationError {
            throw error
        } catch {
            let reason = "\(what) failed: \(error)"
            Self.logger.warning("\(reason, privacy: .public)")
            problems.append(reason)
            return nil
        }
    }

    private func milliseconds(since start: DispatchTime) -> Int64 {
        Int64((DispatchTime.now().uptimeNanoseconds - start.uptimeNanoseconds) / 1_000_000)
    }
}
