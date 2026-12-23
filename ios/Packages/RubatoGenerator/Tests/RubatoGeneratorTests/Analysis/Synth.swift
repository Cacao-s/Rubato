import Foundation
import RubatoCore

@testable import RubatoGenerator

enum Synth {
    static let sr = AnalysisAudio.sampleRate

    static func silence(_ sec: Double, sr: Int = sr) -> [Float] {
        [Float](repeating: 0, count: (sec * Double(sr)).roundToInt())
    }

    static func sine(_ freq: Double, _ sec: Double, _ sr: Int, amp: Double = 0.5) -> [Float] {
        (0..<(sec * Double(sr)).roundToInt()).map {
            Float(amp * sin(2.0 * Double.pi * freq * Double($0) / Double(sr)))
        }
    }

    static func whiteNoise(_ length: Int, _ amp: Float, seed: Int) -> [Float] {
        let r = KotlinRandom(seed)
        return (0..<length).map { _ in (r.nextFloat() * 2 - 1) * amp }
    }

    static func addClick(_ buf: inout [Float], _ timeSec: Double, amp: Float = 0.8, sr: Int = sr, seed: Int = 1) {
        let r = KotlinRandom(seed + Int(timeSec * 1000))
        let start = (timeSec * Double(sr)).roundToInt()
        for i in 0..<Int(0.03 * Double(sr)) {
            let idx = start + i
            if !buf.indices.contains(idx) { break }
            let env = Float(exp(-Double(i) / (0.003 * Double(sr))))
            buf[idx] += amp * env * (i == 0 ? 1 : r.nextFloat() * 2 - 1)
        }
    }

    static func addToneBurst(
        _ buf: inout [Float], _ freq: Double, _ startSec: Double, _ durSec: Double, amp: Double = 0.5,
        attackSec: Double = 0.005, releaseSec: Double = 0.02, sr: Int = sr
    ) {
        let rate = Double(sr)
        let start = (startSec * rate).roundToInt()
        let len = (durSec * rate).roundToInt()
        let attack = max((attackSec * rate).roundToInt(), 1)
        let release = max((releaseSec * rate).roundToInt(), 1)
        for i in 0..<len {
            let idx = start + i
            if !buf.indices.contains(idx) { break }
            var env = 1.0
            if i < attack {
                env = 0.5 - 0.5 * cos(Double.pi * Double(i) / Double(attack))
            } else if i > len - release {
                env = 0.5 - 0.5 * cos(Double.pi * Double(len - i) / Double(release))
            }
            buf[idx] += Float(amp * env * sin(2.0 * Double.pi * freq * Double(i) / rate))
        }
    }

    static func addKick(_ buf: inout [Float], _ timeSec: Double, amp: Double = 0.8, sr: Int = sr) {
        let rate = Double(sr)
        let start = (timeSec * rate).roundToInt()
        var phase = 0.0
        for i in 0..<Int(0.25 * rate) {
            let idx = start + i
            if !buf.indices.contains(idx) { break }
            let t = Double(i) / rate
            let freq = 45.0 + 35.0 * exp(-t / 0.03)
            phase += 2.0 * Double.pi * freq / rate
            let attack = Double(i) < 0.002 * rate ? Double(i) / (0.002 * rate) : 1.0
            buf[idx] += Float(amp * attack * exp(-t / 0.06) * sin(phase))
        }
    }

    static func addSnare(_ buf: inout [Float], _ timeSec: Double, amp: Double = 0.5, sr: Int = sr, seed: Int = 7) {
        let r = KotlinRandom(seed + Int(timeSec * 1000))
        let start = (timeSec * Double(sr)).roundToInt()
        for i in 0..<Int(0.2 * Double(sr)) {
            let idx = start + i
            if !buf.indices.contains(idx) { break }
            let t = Double(i) / Double(sr)
            let noise = r.nextDouble() * 2.0 - 1.0
            let body = 0.6 * noise + 0.4 * sin(2.0 * Double.pi * 200.0 * t)
            buf[idx] += Float(amp * exp(-t / 0.04) * body)
        }
    }

    static func addHat(_ buf: inout [Float], _ timeSec: Double, amp: Double = 0.3, sr: Int = sr, seed: Int = 11) {
        let r = KotlinRandom(seed + Int(timeSec * 1000))
        let start = (timeSec * Double(sr)).roundToInt()
        var prev = 0.0
        for i in 0..<Int(0.08 * Double(sr)) {
            let idx = start + i
            if !buf.indices.contains(idx) { break }
            let t = Double(i) / Double(sr)
            let noise = r.nextDouble() * 2.0 - 1.0
            buf[idx] += Float(amp * exp(-t / 0.015) * (noise - prev) * 0.5)
            prev = noise
        }
    }

    private static func times(from start: Double, step: Double, below end: Double) -> [Double] {
        var result: [Double] = []
        var t = start
        while t < end {
            result.append(t)
            t += step
        }
        return result
    }

    static func clickTrack(_ bpm: Double, _ sec: Double, startSec: Double = 0.5, sr: Int = sr) -> ([Float], [Double]) {
        var buf = silence(sec, sr: sr)
        let times = times(from: startSec, step: 60.0 / bpm, below: sec - 0.1)
        for t in times { addClick(&buf, t, sr: sr) }
        return (buf, times)
    }

    static func drumLoop(
        _ bpm: Double, _ sec: Double, startSec: Double = 0.5, firstBeatInBar: Int = 0, sr: Int = sr
    ) -> ([Float], [Double], [Bool]) {
        var buf = silence(sec, sr: sr)
        let beat = 60.0 / bpm
        let times = times(from: startSec, step: beat, below: sec - 0.3)
        var downbeat: [Bool] = []
        for (i, t) in times.enumerated() {
            let pos = (i + firstBeatInBar) % 4
            downbeat.append(pos == 0)
            if pos == 0 { addKick(&buf, t, sr: sr) }
            if pos == 1 || pos == 3 { addSnare(&buf, t, sr: sr) }
            addHat(&buf, t, sr: sr)
            addHat(&buf, t + beat / 2, amp: 0.2, sr: sr)
        }
        return (buf, times, downbeat)
    }

    static func toPcm16Stereo(_ left: [Float], _ right: [Float]? = nil) -> [Int16] {
        let right = right ?? left
        precondition(left.count == right.count)
        var out = [Int16](repeating: 0, count: left.count * 2)
        for i in left.indices {
            out[2 * i] = toShort(left[i])
            out[2 * i + 1] = toShort(right[i])
        }
        return out
    }

    private static func toShort(_ v: Float) -> Int16 { Int16(min(max((v * 32767).roundToInt(), -32768), 32767)) }
}

func nearestDistance(_ values: [Double], _ target: Double) -> Double {
    values.map { abs($0 - target) }.min() ?? .infinity
}
