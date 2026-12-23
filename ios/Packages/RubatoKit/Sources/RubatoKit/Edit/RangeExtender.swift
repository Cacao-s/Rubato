import RubatoCore
import RubatoGenerator
import RubatoModels

struct RangeExtender: Sendable {
    static let padMs: Int64 = 4_000
    private static let decodeShare: Float = 0.35
    private static let signalShare: Float = 0.2
    private static let modelShare: Float = 0.4

    let files: SongFiles
    let decoder: any SongDecoding

    func extend(
        _ chart: Chart, songUri: String, missing: [TimeSpan], newStartMs: Int64, newEndMs: Int64,
        onProgress: @escaping @Sendable (_ segment: Int, _ total: Int, _ fraction: Float) -> Void
    ) async throws -> Chart {
        guard let url = files.url(songUri) else { throw SongUnavailableException("no file for \(songUri)") }
        var current = chart
        for (index, span) in missing.enumerated() {
            let report: @Sendable (Float) -> Void = { onProgress(index, missing.count, $0) }
            report(0)
            let pcm = try await decoder.decode(
                url, startUs: max(0, span.startMs - Self.padMs) * 1000, endUs: (span.endMs + Self.padMs) * 1000,
                onProgress: { report($0 * Self.decodeShare) })
            try Task.checkCancellation()
            let audio = AnalysisAudio.fromPcm16(pcm.samples, channels: DecodedPcm.channels, sampleRate: pcm.sampleRate)
            let signal = SignalAnalyzer().analyze(audio)
            report(Self.decodeShare + Self.signalShare)
            try Task.checkCancellation()
            let model = try ModelAnalyzer().analyze(
                audio, onProgress: { report(Self.decodeShare + Self.signalShare + $0 * Self.modelShare) },
                isCancelled: { Task.isCancelled })
            try Task.checkCancellation()
            let input = AnalysisInput.of(
                signal, pitchNotes: model.notes, voiceSegments: model.voice, audioStartMs: pcm.startUs / 1000)
            current = try ChartGenerator.extend(
                current, span: span, input: input, rangeStartMs: newStartMs, rangeEndMs: newEndMs
            ).chart
            report(1)
        }
        return current
    }
}

extension GenerationPipeline {
    public func extend(
        _ chart: Chart, songUri: String, missing: [TimeSpan], newStartMs: Int64, newEndMs: Int64,
        onProgress: @escaping @Sendable (_ segment: Int, _ total: Int, _ fraction: Float) -> Void
    ) async throws -> Chart {
        try await RangeExtender(files: files, decoder: decoder).extend(
            chart, songUri: songUri, missing: missing, newStartMs: newStartMs, newEndMs: newEndMs,
            onProgress: onProgress)
    }
}
