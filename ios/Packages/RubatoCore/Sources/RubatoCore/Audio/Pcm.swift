import Foundation

private func floorDiv(_ a: Int64, _ b: Int64) -> Int64 { (a - floorMod(a, b)) / b }

public func usToFrames(_ us: Int64, _ sampleRate: Int) -> Int64 { floorDiv(us * Int64(sampleRate), 1_000_000) }

public func framesToUs(_ frames: Int64, _ sampleRate: Int) -> Int64 { floorDiv(frames * 1_000_000, Int64(sampleRate)) }

public struct DecodedPcm: Sendable {
    public static let channels = 2

    public let sampleRate: Int
    public let startFrame: Int64
    public let samples: [Int16]
    public let decoderName: String?

    public init(sampleRate: Int, startFrame: Int64, samples: [Int16], decoderName: String? = nil) {
        self.sampleRate = sampleRate
        self.startFrame = startFrame
        self.samples = samples
        self.decoderName = decoderName
    }

    public var frameCount: Int { samples.count / Self.channels }
    public var endFrame: Int64 { startFrame + Int64(frameCount) }
    public var startUs: Int64 { framesToUs(startFrame, sampleRate) }
    public var endUs: Int64 { framesToUs(endFrame, sampleRate) }
}

public final class PcmRangeCollector {
    public let sampleRate: Int
    public let startFrame: Int64
    public let endFrame: Int64

    private let offsetFrames: Int64
    private let capacityFrames: Int
    private var out: [Int16]
    private var decoderFrame: Int64 = 0
    private var written = 0

    public init(sampleRate: Int, startUs: Int64, endUs: Int64, offsetFrames: Int64 = 0) {
        precondition(sampleRate > 0, "sampleRate must be positive")
        self.sampleRate = sampleRate
        self.offsetFrames = offsetFrames
        startFrame = usToFrames(startUs, sampleRate)
        endFrame = usToFrames(endUs, sampleRate)
        precondition(endFrame >= startFrame, "range end before start")
        let frames = endFrame - startFrame
        precondition(frames * Int64(DecodedPcm.channels) <= Int64(Int32.max), "range too long")
        capacityFrames = Int(frames)
        out = [Int16](repeating: 0, count: capacityFrames * DecodedPcm.channels)
        let leadingSilence = -(startFrame + offsetFrames)
        if leadingSilence > 0 {
            written = Int(min(leadingSilence, Int64(capacityFrames)))
        }
    }

    public var isComplete: Bool { written >= capacityFrames }

    public var progress: Float {
        let target = endFrame + offsetFrames
        if target <= 0 || isComplete { return 1 }
        return min(max(Float(decoderFrame) / Float(target), 0), 1)
    }

    /// The decoder jumped over these frames.
    public func skip(_ frames: Int64) { decoderFrame += frames }

    @discardableResult
    public func acceptPcm16<C: RandomAccessCollection>(_ src: C, channelCount: Int) -> Bool
    where C.Element == Int16, C.Index == Int {
        let first = src.startIndex
        return accept(src.count, channelCount) { src[first + $0] }
    }

    @discardableResult
    public func acceptPcm16(_ src: UnsafeBufferPointer<Int16>, channelCount: Int) -> Bool {
        accept(src.count, channelCount) { src[$0] }
    }

    @discardableResult
    public func acceptFloat<C: RandomAccessCollection>(_ src: C, channelCount: Int) -> Bool
    where C.Element == Float, C.Index == Int {
        let first = src.startIndex
        return accept(src.count, channelCount) { floatToPcm16(src[first + $0]) }
    }

    private func accept(_ samples: Int, _ channelCount: Int, _ read: (Int) -> Int16) -> Bool {
        precondition(channelCount >= 1, "channelCount must be positive")
        let frames = samples / channelCount
        let nextNeeded = startFrame + offsetFrames + Int64(written)
        let skip = Int(min(max(nextNeeded - decoderFrame, 0), Int64(frames)))
        let take = max(min(frames - skip, capacityFrames - written), 0)
        for i in 0..<take {
            let base = (skip + i) * channelCount
            let left = read(base)
            let right = channelCount == 1 ? left : read(base + 1)
            let o = (written + i) * DecodedPcm.channels
            out[o] = left
            out[o + 1] = right
        }
        written += take
        decoderFrame += Int64(frames)
        return isComplete
    }

    public func finish(decoderName: String? = nil) -> DecodedPcm {
        out.removeLast(out.count - written * DecodedPcm.channels)
        return DecodedPcm(sampleRate: sampleRate, startFrame: startFrame, samples: out, decoderName: decoderName)
    }
}

public struct PcmReader: Sendable {
    private let pcm: DecodedPcm

    public init(_ pcm: DecodedPcm) { self.pcm = pcm }

    public func read(firstSongFrame: Int64, frames: Int, out: inout [Int16]) {
        let channels = DecodedPcm.channels
        let from = max(firstSongFrame, pcm.startFrame)
        let to = min(firstSongFrame + Int64(frames), pcm.endFrame)
        precondition(out.count >= frames * channels, "output too small")
        out.withUnsafeMutableBufferPointer { dst in
            let base = dst.baseAddress!
            if from >= to {
                base.update(repeating: 0, count: frames * channels)
                return
            }
            let lead = Int(from - firstSongFrame)
            let count = Int(to - from)
            if lead > 0 { base.update(repeating: 0, count: lead * channels) }
            pcm.samples.withUnsafeBufferPointer { src in
                (base + lead * channels).update(
                    from: src.baseAddress! + Int(from - pcm.startFrame) * channels, count: count * channels)
            }
            let tail = lead + count
            if tail < frames { (base + tail * channels).update(repeating: 0, count: (frames - tail) * channels) }
        }
    }
}

public func floatToPcm16(_ value: Float) -> Int16 {
    if value.isNaN { return 0 }
    return Int16((min(max(value, -1), 1) * 32767).roundToInt())
}
