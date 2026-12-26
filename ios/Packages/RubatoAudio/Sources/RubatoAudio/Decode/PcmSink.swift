import RubatoCore

/// Collects the requested range while a decoder runs, and reports progress and the waveform on the way.
struct PcmSink {
    private static let progressStep: Float = 0.01

    let startUs: Int64
    let endUs: Int64
    let offsetFrames: Int64
    let waveform: WaveformRequest?
    /// Without it only the waveform is made, whatever the length of the song.
    let keepsSamples: Bool
    let onProgress: (Float) -> Void

    private var collector: PcmRangeCollector?
    private var builder: WaveformBuilder?
    private var skipped: Int64 = 0
    private var position: Int64 = 0
    private var rate = 0
    private var reported: Float = -1

    init(
        startUs: Int64, endUs: Int64, offsetFrames: Int64 = 0, waveform: WaveformRequest? = nil, keepsSamples: Bool = true,
        onProgress: @escaping (Float) -> Void = { _ in }
    ) {
        self.startUs = startUs
        self.endUs = endUs
        self.offsetFrames = offsetFrames
        self.waveform = waveform
        self.keepsSamples = keepsSamples
        self.onProgress = onProgress
    }

    /// The decoder starts, or goes on, this many frames later.
    mutating func skip(_ frames: Int64) {
        skipped += frames
        collector?.skip(frames)
    }

    /// Returns false once the range is full.
    mutating func accept(_ samples: UnsafeBufferPointer<Int16>, sampleRate: Int, channelCount: Int) throws -> Bool {
        guard keepsSamples else { return outline(samples, sampleRate: sampleRate, channelCount: channelCount) }
        let target = try collector(sampleRate)
        target.acceptPcm16(samples, channelCount: channelCount)
        builder?.accept(samples, channelCount: channelCount)
        report(target.isComplete ? 1 : target.progress, last: target.isComplete)
        return !target.isComplete
    }

    private mutating func outline(_ samples: UnsafeBufferPointer<Int16>, sampleRate: Int, channelCount: Int) -> Bool {
        let end = usToFrames(endUs, sampleRate) + offsetFrames
        if builder == nil {
            rate = sampleRate
            builder = waveform.map { WaveformBuilder($0, sampleRate: sampleRate, startFrame: 0, endFrame: end - offsetFrames, offsetFrames: offsetFrames) }
        }
        builder?.accept(samples, channelCount: channelCount)
        position += Int64(samples.count / channelCount)
        report(end > 0 ? min(Float(position) / Float(end), 1) : 1, last: position >= end)
        return position < end
    }

    mutating func finish(decoderName: String) throws -> DecodedPcm {
        if !keepsSamples, builder != nil {
            if reported < 1 { report(1, last: true) }
            return DecodedPcm(sampleRate: rate, startFrame: 0, samples: [], decoderName: decoderName)
        }
        guard let collector else { throw AudioDecodeException("no audio in file") }
        if !collector.isComplete { report(1, last: true) }
        return collector.finish(decoderName: decoderName)
    }

    private mutating func collector(_ sampleRate: Int) throws -> PcmRangeCollector {
        if let collector {
            guard collector.sampleRate == sampleRate else {
                throw AudioDecodeException("sample rate changed: \(collector.sampleRate) -> \(sampleRate)")
            }
            return collector
        }
        let made = PcmRangeCollector(sampleRate: sampleRate, startUs: startUs, endUs: endUs, offsetFrames: offsetFrames)
        made.skip(skipped)
        collector = made
        builder = waveform.map {
            WaveformBuilder($0, sampleRate: sampleRate, startFrame: made.startFrame, endFrame: made.endFrame, offsetFrames: offsetFrames)
        }
        return made
    }

    private mutating func report(_ progress: Float, last: Bool) {
        guard progress - reported >= Self.progressStep || last else { return }
        reported = progress
        onProgress(progress)
        if let waveform, let builder { waveform.onPeaks(builder.peaks) }
    }
}
