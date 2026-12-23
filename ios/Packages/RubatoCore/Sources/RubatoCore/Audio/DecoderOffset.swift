public struct DecoderOffset: Equatable, Sendable {
    public var decoderName: String
    public var sdk: Int
    public var fingerprint: String
    public var offsetFrames: Int64
    public var measuredAt: Int64

    public init(decoderName: String, sdk: Int, fingerprint: String, offsetFrames: Int64, measuredAt: Int64) {
        self.decoderName = decoderName
        self.sdk = sdk
        self.fingerprint = fingerprint
        self.offsetFrames = offsetFrames
        self.measuredAt = measuredAt
    }

    public func isValidFor(decoderName: String, sdk: Int, fingerprint: String) -> Bool {
        self.decoderName == decoderName && self.sdk == sdk && self.fingerprint == fingerprint
    }
}

public enum PulseLocator {
    public static func locate<C: RandomAccessCollection>(
        _ pcm: C, channelCount: Int, minPeak: Int = 8_192, minPeakToRms: Double = 8.0
    ) -> Int? where C.Element == Int16, C.Index == Int {
        let frames = pcm.count / channelCount
        if frames == 0 { return nil }
        let base = pcm.startIndex
        var peakFrame = -1
        var peak = 0
        var sumSquares = 0.0
        for f in 0..<frames {
            var mixed = 0
            for c in 0..<channelCount { mixed += Int(pcm[base + f * channelCount + c]) }
            let value = abs(mixed / channelCount)
            sumSquares += Double(value) * Double(value)
            if value > peak {
                peak = value
                peakFrame = f
            }
        }
        if peak < minPeak { return nil }
        let rms = (sumSquares / Double(frames)).squareRoot()
        if rms > 0 && Double(peak) / rms < minPeakToRms { return nil }
        return peakFrame
    }

    public static func offsetFrames(foundFrame: Int, expectedFrame: Int) -> Int64 {
        Int64(foundFrame - expectedFrame)
    }
}
