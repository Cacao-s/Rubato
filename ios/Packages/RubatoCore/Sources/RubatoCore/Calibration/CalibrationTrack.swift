public enum CalibrationTrack {
    public static let leadUs: Int64 = 1_000_000
    public static let tailUs: Int64 = 1_500_000
    public static let beatCount = CalibrationParams.tapCount + CalibrationParams.extraBeats

    public static func beatTimeUs(_ index: Int) -> Int64 { leadUs + Int64(index) * CalibrationParams.beatIntervalUs }

    public static var beatTimesMs: [Double] { (0..<beatCount).map { Double(beatTimeUs($0)) / 1000.0 } }

    public static var lengthUs: Int64 { beatTimeUs(beatCount - 1) + tailUs }

    public static func render(sampleRate: Int, click: HitSound? = nil) -> [Int16] {
        let click = click ?? HitSound.click(sampleRate: sampleRate)
        precondition(click.sampleRate == sampleRate, "click sample rate mismatch")
        let frames = Int(usToFrames(lengthUs, sampleRate))
        var out = [Int16](repeating: 0, count: frames * 2)
        for beat in 0..<beatCount {
            let start = Int(usToFrames(beatTimeUs(beat), sampleRate))
            for f in 0..<click.frameCount {
                let at = start + f
                if at >= frames { break }
                for c in 0...1 {
                    let value = click.samples[f * 2 + c] * Float(Int16.max)
                    out[at * 2 + c] = Int16(min(max(value, -32768), 32767))
                }
            }
        }
        return out
    }
}
