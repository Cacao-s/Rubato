import Foundation
import RubatoCore
import RubatoGenerator
import RubatoModels

public enum GenerationStage: Int, CaseIterable, Sendable {
    case decode
    case beats
    case melody
    case notes

    public var label: StringKey {
        switch self {
        case .decode: .s4_stage_decode
        case .beats: .s4_stage_beats
        case .melody: .s4_stage_melody
        case .notes: .s4_stage_notes
        }
    }

    public var weight: Float {
        switch self {
        case .decode: 0.35
        case .beats: 0.2
        case .melody: 0.4
        case .notes: 0.05
        }
    }

    /// Progress of the whole run while this stage is at `progress`.
    public func overall(_ progress: Float) -> Float {
        let done = Self.allCases.filter { $0.rawValue < rawValue }.reduce(Float(0)) { $0 + $1.weight }
        return min(max(done + weight * min(max(progress, 0), 1), 0), 1)
    }
}

public struct Generated: Sendable {
    public let song: PlayableSong
    public let counts: NoteCounts
    public let decodeMs: Int64
    public let analysisMs: Int64
    public let modelMs: Int64
    public let generateMs: Int64
    /// Why an AI model did not run; the rules then fall back.
    public let modelProblems: [String]
    /// What the song sounds like in the range; nil when that says nothing.
    public let print: SongPrint?

    public init(
        song: PlayableSong, counts: NoteCounts, decodeMs: Int64, analysisMs: Int64, modelMs: Int64, generateMs: Int64,
        modelProblems: [String], print: SongPrint? = nil
    ) {
        self.song = song
        self.counts = counts
        self.decodeMs = decodeMs
        self.analysisMs = analysisMs
        self.modelMs = modelMs
        self.generateMs = generateMs
        self.modelProblems = modelProblems
        self.print = print
    }
}

public typealias GenerationProgress = @Sendable (GenerationStage, Float) -> Void

/// Turns a song into a chart. `AppEnvironment` holds one so tests can replace it.
public protocol ChartGenerating: Sendable {
    func run(
        _ song: SongInfo, startMs: Int64, endMs: Int64, onProgress: @escaping GenerationProgress
    ) async throws -> Generated

    func extend(
        _ chart: Chart, songUri: String, missing: [TimeSpan], newStartMs: Int64, newEndMs: Int64,
        onProgress: @escaping @Sendable (_ segment: Int, _ total: Int, _ fraction: Float) -> Void
    ) async throws -> Chart
}

public struct GenerationPipeline: ChartGenerating {
    public static let decodeLeadMs: Int64 = 8_000
    public static let decodeTailMs: Int64 = 1_500
    public static let analysisPadMs: Int64 = 4_000

    let files: SongFiles
    let decoder: any SongDecoding

    public init(files: SongFiles, decoder: any SongDecoding) {
        self.files = files
        self.decoder = decoder
    }

    public func run(
        _ song: SongInfo, startMs: Int64, endMs: Int64, onProgress: @escaping GenerationProgress
    ) async throws -> Generated {
        onProgress(.decode, 0)
        guard let url = files.url(song.uri) else { throw SongUnavailableException("no file for \(song.uri)") }
        let t0 = DispatchTime.now().uptimeNanoseconds
        let pcm = try await decoder.decode(
            url, startUs: max(0, startMs - Self.decodeLeadMs) * 1000,
            endUs: (endMs + max(Self.analysisPadMs, Self.decodeTailMs)) * 1000,
            onProgress: { onProgress(.decode, $0) })
        let t1 = DispatchTime.now().uptimeNanoseconds
        try Task.checkCancellation()

        let rate = pcm.sampleRate
        let frames = Int64(pcm.frameCount)
        let from = min(max(usToFrames(max(startMs - Self.analysisPadMs, 0) * 1000, rate) - pcm.startFrame, 0), frames)
        let to = min(max(usToFrames((endMs + Self.analysisPadMs) * 1000, rate) - pcm.startFrame, from), frames)
        let audioStartMs = framesToUs(pcm.startFrame + from, rate) / 1000

        onProgress(.beats, 0)
        let audio = pcm.samples.withUnsafeBufferPointer {
            AnalysisAudio.fromPcm16(
                UnsafeBufferPointer(rebasing: $0[Int(from) * DecodedPcm.channels..<Int(to) * DecodedPcm.channels]),
                channels: DecodedPcm.channels, sampleRate: rate)
        }
        try Task.checkCancellation()
        onProgress(.beats, 0.2)
        let onsets = SuperFlux().analyze(audio)
        try Task.checkCancellation()
        onProgress(.beats, 0.8)
        let beats = BeatTracker().track(onsets)
        let t2 = DispatchTime.now().uptimeNanoseconds
        try Task.checkCancellation()

        onProgress(.melody, 0)
        let model = try ModelAnalyzer().analyze(
            audio, onProgress: { onProgress(.melody, $0) }, isCancelled: { Task.isCancelled })
        let t3 = DispatchTime.now().uptimeNanoseconds
        try Task.checkCancellation()

        onProgress(.notes, 0)
        let signal = SignalAnalysis(audio: audio, onsets: onsets, beats: beats)
        let generated = try ChartGenerator.generate(
            AnalysisInput.of(signal, pitchNotes: model.notes, voiceSegments: model.voice, audioStartMs: audioStartMs),
            rangeStartMs: startMs, rangeEndMs: endMs)
        let t4 = DispatchTime.now().uptimeNanoseconds
        let playable = generated.chart.playableNotes(rangeStartMs: startMs, rangeEndMs: endMs)
        onProgress(.notes, 1)
        return Generated(
            song: PlayableSong(
                title: song.title, artist: song.artist, pcm: nil, chart: generated.chart, rangeStartMs: startMs,
                rangeEndMs: endMs, difficulty: generated.difficulty),
            counts: ChartStats.counts(playable),
            decodeMs: Int64((t1 - t0) / 1_000_000), analysisMs: Int64((t2 - t1) / 1_000_000), modelMs: Int64((t3 - t2) / 1_000_000),
            generateMs: Int64((t4 - t3) / 1_000_000), modelProblems: model.problems,
            print: SongListener.print(pcm, startMs: startMs, endMs: endMs))
    }
}
