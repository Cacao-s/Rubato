import AVFoundation
import RubatoCore

public struct AudioFileDecoder: Sendable {
    public static let decoderName = "AVFoundation"

    private static let progressStep: Float = 0.01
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
        let (asset, loadedTrack) = try await openAsset(source)
        nonisolated(unsafe) let track = loadedTrack
        let cancelled = Locked(false)
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                Self.queue.async {
                    continuation.resume(with: Result {
                        try Self.read(asset, track, startUs, endUs, waveform, onProgress) { cancelled.withLock { $0 } }
                    })
                }
            }
        } onCancel: {
            cancelled.withLock { $0 = true }
        }
    }

    private static func read(
        _ asset: AVURLAsset, _ track: AVAssetTrack, _ startUs: Int64, _ endUs: Int64, _ waveform: WaveformRequest?,
        _ onProgress: (Float) -> Void, isCancelled: () -> Bool
    ) throws -> DecodedPcm {
        let offsetFrames = asset.url.isFileURL ? Mp3EncoderDelay.untrimmedFrames(in: asset.url) : 0

        let reader: AVAssetReader
        do {
            reader = try AVAssetReader(asset: asset)
        } catch {
            throw AudioDecodeException("cannot create reader", underlying: error)
        }
        let output = AVAssetReaderTrackOutput(
            track: track,
            outputSettings: [
                AVFormatIDKey: kAudioFormatLinearPCM,
                AVLinearPCMBitDepthKey: 16,
                AVLinearPCMIsFloatKey: false,
                AVLinearPCMIsBigEndianKey: false,
                AVLinearPCMIsNonInterleaved: false,
            ])
        output.alwaysCopiesSampleData = false
        guard reader.canAdd(output) else { throw AudioDecodeException("unsupported format") }
        reader.add(output)
        guard reader.startReading() else { throw AudioDecodeException("cannot start reading", underlying: reader.error) }
        defer { reader.cancelReading() }

        var collector: PcmRangeCollector?
        var builder: WaveformBuilder?
        var chunk: [Int16] = []
        var reported: Float = -1

        while true {
            if isCancelled() { throw CancellationError() }
            let more = try autoreleasepool { () throws -> Bool in
                guard let buffer = output.copyNextSampleBuffer() else { return false }
                guard let data = CMSampleBufferGetDataBuffer(buffer) else { return true }
                let format = CMSampleBufferGetFormatDescription(buffer).flatMap(CMAudioFormatDescriptionGetStreamBasicDescription)
                guard let format = format?.pointee else { throw AudioDecodeException("missing output format") }
                let rate = Int(format.mSampleRate)
                let channelCount = Int(format.mChannelsPerFrame)
                if let collector, collector.sampleRate != rate {
                    throw AudioDecodeException("sample rate changed: \(collector.sampleRate) -> \(rate)")
                }
                let target = collector ?? PcmRangeCollector(
                    sampleRate: rate, startUs: startUs, endUs: endUs, offsetFrames: offsetFrames)
                if collector == nil {
                    collector = target
                    builder = waveform.map {
                        WaveformBuilder($0, sampleRate: rate, startFrame: target.startFrame, endFrame: target.endFrame, offsetFrames: offsetFrames)
                    }
                }

                let bytes = CMBlockBufferGetDataLength(data)
                let count = bytes / MemoryLayout<Int16>.size
                if chunk.count < count { chunk = [Int16](repeating: 0, count: count) }
                let status = chunk.withUnsafeMutableBytes {
                    CMBlockBufferCopyDataBytes(data, atOffset: 0, dataLength: bytes, destination: $0.baseAddress!)
                }
                guard status == kCMBlockBufferNoErr else { throw AudioDecodeException("cannot copy samples: \(status)") }
                chunk.withUnsafeBufferPointer {
                    let samples = UnsafeBufferPointer(rebasing: $0[0..<count])
                    target.acceptPcm16(samples, channelCount: channelCount)
                    builder?.accept(samples, channelCount: channelCount)
                }
                return !target.isComplete
            }
            if let collector {
                let progress = more ? collector.progress : 1
                if progress - reported >= Self.progressStep || !more {
                    reported = progress
                    onProgress(progress)
                    if let waveform, let builder { waveform.onPeaks(builder.peaks) }
                }
            }
            if !more { break }
        }

        if reader.status == .failed { throw AudioDecodeException("decoder failed", underlying: reader.error) }
        guard let collector else { throw AudioDecodeException("no audio in file") }
        return collector.finish(decoderName: Self.decoderName)
    }
}
