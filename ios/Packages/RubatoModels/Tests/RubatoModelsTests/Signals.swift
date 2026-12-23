import Foundation
import RubatoGenerator
import Testing

let sampleRate = AnalysisAudio.sampleRate

struct SeededGenerator: RandomNumberGenerator {
    var state: UInt64

    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }
}

func addSine(_ buffer: inout [Float], freq: Double, startSec: Double, durSec: Double, amp: Double = 0.5) {
    let start = Int(startSec * Double(sampleRate))
    let length = Int(durSec * Double(sampleRate))
    let fade = Double(Int(0.01 * Double(sampleRate)))
    for i in 0..<length where start + i < buffer.count {
        let envelope = min(1, Double(i) / fade, Double(length - i) / fade)
        buffer[start + i] += Float(amp * envelope * sin(2 * .pi * freq * Double(i) / Double(sampleRate)))
    }
}

func melody(_ seconds: Double, seed: UInt64) -> [Float] {
    var random = SeededGenerator(state: seed)
    var audio = (0..<Int(seconds * Double(sampleRate))).map { _ in Float.random(in: -0.005...0.005, using: &random) }
    var t = 0.2
    while t < seconds - 0.7 {
        let midi = Int.random(in: 55..<77, using: &random)
        let duration = Double.random(in: 0.2..<0.6, using: &random)
        addSine(&audio, freq: 440 * pow(2, Double(midi - 69) / 12), startSec: t, durSec: duration, amp: 0.4)
        t += duration + 0.05
    }
    return audio
}

enum Fixture {
    static func chirp(_ length: Int) -> [Float] {
        (0..<length).map { Float(($0 * $0 / 64) % 65_536 - 32_768) / 65_536 }
    }

    static func floats(_ name: String) throws -> [Float] {
        let url = try #require(Bundle.module.url(forResource: name, withExtension: "f32", subdirectory: "Fixtures"))
        return try Data(contentsOf: url).withUnsafeBytes { Array($0.bindMemory(to: Float.self)) }
    }
}

func largestDifference(_ a: [Float], _ b: [Float]) -> Float {
    precondition(a.count == b.count)
    return zip(a, b).map { $0.isNaN || $1.isNaN ? .infinity : abs($0 - $1) }.max() ?? 0
}
