import RubatoCore

public struct WaveformRequest: Sendable {
    public var fromMs: Int64
    public var toMs: Int64
    public var buckets: Int
    public var onPeaks: @Sendable ([Float]) -> Void

    public init(fromMs: Int64, toMs: Int64, buckets: Int, onPeaks: @escaping @Sendable ([Float]) -> Void) {
        self.fromMs = fromMs
        self.toMs = toMs
        self.buckets = buckets
        self.onPeaks = onPeaks
    }
}

struct WaveformBuilder {
    private static let stride: Int64 = 32

    private(set) var peaks: [Float]
    private let from: Int64
    private let total: Int64
    private let limit: Int64
    private var chunkStart: Int64
    private var bucket = 0
    private var next: Int64 = 0
    private var peak = 0

    init(_ request: WaveformRequest, sampleRate: Int, startFrame: Int64, endFrame: Int64, offsetFrames: Int64) {
        precondition(request.buckets > 0, "buckets must be positive")
        peaks = [Float](repeating: 0, count: request.buckets)
        from = request.fromMs * Int64(sampleRate) / 1000 - startFrame
        total = max(request.toMs - request.fromMs, 0) * Int64(sampleRate) / 1000
        limit = endFrame - startFrame
        chunkStart = -(startFrame + offsetFrames)
        next = max(from, 0)
    }

    mutating func accept(_ samples: UnsafeBufferPointer<Int16>, channelCount: Int) {
        let chunkEnd = chunkStart + Int64(samples.count / channelCount)
        while bucket < peaks.count && next < limit {
            let end = bucketEnd(bucket)
            while next < end && next < limit {
                if next >= chunkEnd {
                    peaks[bucket] = Float(peak) / 32768
                    chunkStart = chunkEnd
                    return
                }
                if next >= chunkStart {
                    peak = max(peak, abs(Int(samples[Int(next - chunkStart) * channelCount])))
                }
                next += Self.stride
            }
            peaks[bucket] = Float(peak) / 32768
            peak = 0
            bucket += 1
            next = max(end, 0)
        }
        chunkStart = chunkEnd
    }

    private func bucketEnd(_ index: Int) -> Int64 { from + total * Int64(index + 1) / Int64(peaks.count) }
}
