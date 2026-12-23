public enum Waveform {
    private static let stride: Int64 = 32

    public static func peaks(_ pcm: DecodedPcm, fromMs: Int64, toMs: Int64, buckets: Int) -> [Float] {
        precondition(buckets > 0, "buckets must be positive")
        var peaks = [Float](repeating: 0, count: buckets)
        if toMs <= fromMs { return peaks }
        let from = fromMs * Int64(pcm.sampleRate) / 1000 - pcm.startFrame
        let total = (toMs - fromMs) * Int64(pcm.sampleRate) / 1000
        for b in 0..<buckets {
            let first = from + total * Int64(b) / Int64(buckets)
            let last = from + total * Int64(b + 1) / Int64(buckets)
            var peak = 0
            var f = max(first, 0)
            while f < last && f < Int64(pcm.frameCount) {
                let v = abs(Int(pcm.samples[Int(f) * DecodedPcm.channels]))
                if v > peak { peak = v }
                f += stride
            }
            peaks[b] = Float(peak) / 32768
        }
        return peaks
    }
}
