import AVFoundation
import RubatoCore

public struct AudioFileDecoder: Sendable {
    public static let decoderName = "AVFoundation"

    private static let maxSampleRate = 48_000.0
    private static let queue = DispatchQueue(label: "com.zeyanlin.rubato.decode", qos: .userInitiated, attributes: .concurrent)

    public init() {}

    public func decode(
        source: AudioSource,
        startUs: Int64,
        endUs: Int64,
        waveform: WaveformRequest? = nil,
        onProgress: @escaping @Sendable (Float) -> Void = { _ in }
    ) async throws -> DecodedPcm {
        precondition(endUs >= startUs, "range end before start")
        if let song = try PacketSong.open(source) {
            return try await Self.onQueue { isCancelled in
                try song.decode(into: PcmSink(startUs: startUs, endUs: endUs, waveform: waveform, onProgress: onProgress), isCancelled: isCancelled)
            }
        }
        let (asset, loadedTrack) = try await openAsset(source)
        let settings = try await Self.outputSettings(loadedTrack)
        nonisolated(unsafe) let track = loadedTrack
        nonisolated(unsafe) let output = settings
        return try await Self.onQueue { isCancelled in
            let sink = PcmSink(
                startUs: startUs, endUs: endUs, offsetFrames: asset.url.isFileURL ? Mp3EncoderDelay.untrimmedFrames(in: asset.url) : 0,
                waveform: waveform, onProgress: onProgress)
            return try Self.read(asset, track, output, into: sink, isCancelled: isCancelled)
        }
    }

    /// Draws the waveform of a song of any length. Nothing of the sound is kept.
    public func waveform(source: AudioSource, _ request: WaveformRequest, onProgress: @escaping @Sendable (Float) -> Void = { _ in }) async throws {
        let endUs = request.toMs * 1000
        if let song = try PacketSong.open(source) {
            return try await Self.onQueue { isCancelled in
                let sink = PcmSink(startUs: 0, endUs: endUs, waveform: request, keepsSamples: false, onProgress: onProgress)
                _ = try song.decode(into: sink, isCancelled: isCancelled)
            }
        }
        let (asset, loadedTrack) = try await Self.openForBrowsing(source)
        let settings = try await Self.outputSettings(loadedTrack)
        nonisolated(unsafe) let track = loadedTrack
        nonisolated(unsafe) let output = settings
        try await Self.onQueue { isCancelled in
            let sink = PcmSink(
                startUs: 0, endUs: endUs, offsetFrames: asset.url.isFileURL ? Mp3EncoderDelay.untrimmedFrames(in: asset.url) : 0,
                waveform: request, keepsSamples: false, onProgress: onProgress)
            _ = try Self.read(asset, track, output, into: sink, isCancelled: isCancelled)
        }
    }

    /// Decodes a piece without going through everything before it, for listening only: `decode` is the exact one.
    public func excerpt(source: AudioSource, startUs: Int64, endUs: Int64) async throws -> DecodedPcm {
        precondition(endUs >= startUs, "range end before start")
        if let song = try PacketSong.open(source) {
            return try await Self.onQueue { try song.decode(into: PcmSink(startUs: startUs, endUs: endUs), jumpingTo: startUs, isCancelled: $0) }
        }
        let (asset, loadedTrack) = try await Self.openForBrowsing(source)
        let settings = try await Self.outputSettings(loadedTrack)
        nonisolated(unsafe) let track = loadedTrack
        nonisolated(unsafe) let output = settings
        return try await Self.onQueue { isCancelled in
            let sink = PcmSink(startUs: startUs, endUs: endUs, offsetFrames: asset.url.isFileURL ? Mp3EncoderDelay.untrimmedFrames(in: asset.url) : 0)
            return try Self.read(asset, track, output, from: startUs, into: sink, isCancelled: isCancelled)
        }
    }

    /// The song opened last stays open: on iPadOS 15 measuring a FLAC file takes seconds.
    private static func openForBrowsing(_ source: AudioSource) async throws -> (asset: AVURLAsset, track: AVAssetTrack) {
        let url = try source.resolve()
        let opening = browsed.withLock { last -> Task<OpenSong, any Error> in
            if let last, last.url == url { return last.song }
            let song = Task {
                let (asset, track) = try await openAsset(source)
                _ = try await asset.load(.duration)
                return OpenSong(asset: asset, track: track)
            }
            last = (url, song)
            return song
        }
        do {
            let song = try await opening.value
            return (song.asset, song.track)
        } catch {
            browsed.withLock { if $0?.url == url { $0 = nil } }
            throw error
        }
    }

    private struct OpenSong: @unchecked Sendable {
        let asset: AVURLAsset
        let track: AVAssetTrack
    }

    private static let browsed = Locked<(url: URL, song: Task<OpenSong, any Error>)?>(nil)

    private static func onQueue<T: Sendable>(_ work: @escaping @Sendable (_ isCancelled: () -> Bool) throws -> T) async throws -> T {
        let cancelled = Locked(false)
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                queue.async { continuation.resume(with: Result { try work { cancelled.withLock { $0 } } }) }
            }
        } onCancel: {
            cancelled.withLock { $0 = true }
        }
    }

    private static func outputSettings(_ track: AVAssetTrack) async throws -> [String: Any] {
        var settings: [String: Any] = [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVLinearPCMBitDepthKey: 16,
            AVLinearPCMIsFloatKey: false,
            AVLinearPCMIsBigEndianKey: false,
            AVLinearPCMIsNonInterleaved: false,
        ]
        let format = try? await track.load(.formatDescriptions).first.flatMap(CMAudioFormatDescriptionGetStreamBasicDescription)?.pointee
        guard let format else { return settings }
        if format.mChannelsPerFrame > 2 { settings[AVNumberOfChannelsKey] = 2 }
        if format.mSampleRate > maxSampleRate {
            settings[AVSampleRateKey] = format.mSampleRate.truncatingRemainder(dividingBy: 44_100) == 0 ? 44_100 : maxSampleRate
        }
        return settings
    }

    private static func read(
        _ asset: AVURLAsset, _ track: AVAssetTrack, _ settings: [String: Any], from startUs: Int64 = 0, into target: PcmSink,
        isCancelled: () -> Bool
    ) throws -> DecodedPcm {
        var sink = target
        var jumped = startUs == 0
        let reader: AVAssetReader
        do {
            reader = try AVAssetReader(asset: asset)
        } catch {
            throw AudioDecodeException("cannot create reader", underlying: error)
        }
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: settings)
        output.alwaysCopiesSampleData = false
        guard reader.canAdd(output) else { throw AudioDecodeException("unsupported format") }
        reader.add(output)
        if startUs > 0 {
            reader.timeRange = CMTimeRange(start: CMTime(value: startUs, timescale: 1_000_000), duration: .positiveInfinity)
        }
        guard reader.startReading() else { throw AudioDecodeException("cannot start reading", underlying: reader.error) }
        defer { reader.cancelReading() }

        var chunk: [Int16] = []
        while true {
            if isCancelled() { throw CancellationError() }
            let more = try autoreleasepool { () throws -> Bool in
                guard let buffer = output.copyNextSampleBuffer() else { return false }
                guard let data = CMSampleBufferGetDataBuffer(buffer) else { return true }
                let format = CMSampleBufferGetFormatDescription(buffer).flatMap(CMAudioFormatDescriptionGetStreamBasicDescription)
                guard let format = format?.pointee else { throw AudioDecodeException("missing output format") }

                if !jumped {
                    jumped = true
                    sink.skip(Int64((CMSampleBufferGetPresentationTimeStamp(buffer).seconds * format.mSampleRate).rounded()))
                }
                let bytes = CMBlockBufferGetDataLength(data)
                let count = bytes / MemoryLayout<Int16>.size
                if chunk.count < count { chunk = [Int16](repeating: 0, count: count) }
                let status = chunk.withUnsafeMutableBytes {
                    CMBlockBufferCopyDataBytes(data, atOffset: 0, dataLength: bytes, destination: $0.baseAddress!)
                }
                guard status == kCMBlockBufferNoErr else { throw AudioDecodeException("cannot copy samples: \(status)") }
                return try chunk.withUnsafeBufferPointer {
                    try sink.accept(
                        UnsafeBufferPointer(rebasing: $0[0..<count]), sampleRate: Int(format.mSampleRate), channelCount: Int(format.mChannelsPerFrame))
                }
            }
            if !more { break }
        }
        if reader.status == .failed { throw AudioDecodeException("decoder failed", underlying: reader.error) }
        return try sink.finish(decoderName: decoderName)
    }
}
