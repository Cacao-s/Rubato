public struct GainEnvelope: Sendable {
    public struct Point: Equatable, Sendable {
        public var songUs: Int64
        public var gain: Float

        public init(songUs: Int64, gain: Float) {
            self.songUs = songUs
            self.gain = gain
        }
    }

    private let points: [Point]

    public init(_ points: [Point]) {
        self.points = points.stableSorted { $0.songUs }
    }

    public func gainAt(_ songUs: Int64) -> Float {
        guard let first = points.first, let last = points.last else { return 1 }
        if songUs <= first.songUs { return first.gain }
        if songUs >= last.songUs { return last.gain }
        let i = points.firstIndex { $0.songUs > songUs }!
        let a = points[i - 1]
        let b = points[i]
        let t = Float(songUs - a.songUs) / Float(b.songUs - a.songUs)
        return a.gain + (b.gain - a.gain) * t
    }

    public func apply(_ samples: inout [Int16], frames: Int, firstSongFrame: Int64, sampleRate: Int) {
        if points.isEmpty { return }
        let startUs = framesToUs(firstSongFrame, sampleRate)
        let endUs = framesToUs(firstSongFrame + Int64(frames), sampleRate)
        if isUnity(startUs, endUs) { return }
        for f in 0..<frames {
            let gain = gainAt(framesToUs(firstSongFrame + Int64(f), sampleRate))
            let i = f * 2
            samples[i] = scale(samples[i], gain)
            samples[i + 1] = scale(samples[i + 1], gain)
        }
    }

    private func isUnity(_ startUs: Int64, _ endUs: Int64) -> Bool {
        gainAt(startUs) == 1 && gainAt(endUs) == 1
            && !points.contains { $0.songUs >= startUs && $0.songUs <= endUs && $0.gain != 1 }
    }

    private func scale(_ sample: Int16, _ gain: Float) -> Int16 {
        Int16(min(max((Float(sample) * gain).roundToInt(), Int(Int16.min)), Int(Int16.max)))
    }

    public static let none = GainEnvelope([])

    public static func fadeInOut(inStartUs: Int64, inEndUs: Int64, outStartUs: Int64, outEndUs: Int64) -> GainEnvelope {
        precondition(inStartUs <= inEndUs && inEndUs <= outStartUs && outStartUs <= outEndUs, "fade points out of order")
        return GainEnvelope([
            Point(songUs: inStartUs, gain: 0),
            Point(songUs: inEndUs, gain: 1),
            Point(songUs: outStartUs, gain: 1),
            Point(songUs: outEndUs, gain: 0),
        ])
    }
}
