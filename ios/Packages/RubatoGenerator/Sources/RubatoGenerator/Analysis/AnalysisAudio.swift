import Foundation

public enum AnalysisAudio {
    public static let sampleRate = 22_050

    public static func fromPcm16(_ pcm: [Int16], channels: Int, sampleRate: Int) -> [Float] {
        pcm.withUnsafeBufferPointer { fromPcm16($0, channels: channels, sampleRate: sampleRate) }
    }

    public static func fromPcm16(_ pcm: UnsafeBufferPointer<Int16>, channels: Int, sampleRate: Int) -> [Float] {
        precondition(channels >= 1, "channels must be >= 1: \(channels)")
        precondition(pcm.count % channels == 0, "pcm length \(pcm.count) is not a multiple of \(channels) channels")
        let frames = pcm.count / channels
        let scale = 1 / (32_768 * Float(channels))
        let read = { (start: Int, dest: UnsafeMutableBufferPointer<Float>, offset: Int, count: Int) in
            for i in 0..<count {
                let base = (start + i) * channels
                var sum = 0
                for c in 0..<channels { sum += Int(pcm[base + c]) }
                dest[offset + i] = Float(sum) * scale
            }
        }
        if sampleRate == Self.sampleRate {
            return [Float](unsafeUninitializedCapacity: frames) { buffer, count in
                read(0, buffer, 0, frames)
                count = frames
            }
        }
        return Resampler(fromRate: sampleRate, toRate: Self.sampleRate).process(inputLength: frames, read: read)
    }

    public static func downmix(_ pcm: [Int16], channels: Int) -> [Float] {
        fromPcm16(pcm, channels: channels, sampleRate: sampleRate)
    }
}

public struct Resampler: Sendable {
    public let fromRate: Int
    public let toRate: Int
    private let beta: Double
    private let up: Int
    private let down: Int
    private let cutoff: Double
    private let halfWidth: Double
    private let reach: Int
    private let taps: Int
    private let i0Beta: Double
    private var table: [Float] = []

    private static let maxTablePhases = 4096
    private static let block = 8192

    public init(fromRate: Int, toRate: Int, zeroCrossings: Int = 16, rolloff: Double = 0.9, beta: Double = 8.6) {
        precondition(fromRate > 0 && toRate > 0, "rates must be positive: \(fromRate) -> \(toRate)")
        precondition(zeroCrossings > 0 && rolloff > 0 && rolloff <= 1)
        self.fromRate = fromRate
        self.toRate = toRate
        self.beta = beta
        let g = Self.gcd(fromRate, toRate)
        up = toRate / g
        down = fromRate / g
        cutoff = 0.5 * min(1.0, Double(toRate) / Double(fromRate)) * rolloff
        halfWidth = Double(zeroCrossings) / (2.0 * cutoff)
        reach = halfWidth.rounded(.up).toInt() + 1
        taps = 2 * reach + 1
        i0Beta = Self.besselI0(beta)
        if up <= Self.maxTablePhases {
            table.reserveCapacity(up * taps)
            for phase in 0..<up { table.append(contentsOf: phaseTaps(phase)) }
        }
    }

    public func outputLength(_ inputLength: Int) -> Int { (inputLength * up + down - 1) / down }

    public func process(_ input: [Float]) -> [Float] {
        input.withUnsafeBufferPointer { source in
            process(inputLength: source.count) { start, dest, offset, count in
                (dest.baseAddress! + offset).update(from: source.baseAddress! + start, count: count)
            }
        }
    }

    public func process(
        inputLength: Int,
        read: (_ start: Int, _ dest: UnsafeMutableBufferPointer<Float>, _ offset: Int, _ count: Int) -> Void
    ) -> [Float] {
        let outLength = outputLength(inputLength)
        return [Float](unsafeUninitializedCapacity: outLength) { out, initialized in
            var scratch: [Float] = []
            var n0 = 0
            while n0 < outLength {
                let n1 = min(outLength, n0 + Self.block)
                let first = baseOf(n0) - reach
                let last = baseOf(n1 - 1) - reach + taps - 1
                let length = last - first + 1
                if scratch.count < length { scratch = [Float](repeating: 0, count: length) }
                scratch.withUnsafeMutableBufferPointer { buffer in
                    for i in 0..<length { buffer[i] = 0 }
                    let lo = max(0, first)
                    let hi = min(inputLength - 1, last)
                    if hi >= lo { read(lo, buffer, lo - first, hi - lo + 1) }
                    if table.isEmpty {
                        for n in n0..<n1 {
                            let pos = n * down
                            let h = phaseTaps(pos % up)
                            out[n] = h.withUnsafeBufferPointer {
                                convolve(buffer, pos / up - reach - first, $0, 0)
                            }
                        }
                    } else {
                        table.withUnsafeBufferPointer { h in
                            for n in n0..<n1 {
                                let pos = n * down
                                out[n] = convolve(buffer, pos / up - reach - first, h, (pos % up) * taps)
                            }
                        }
                    }
                }
                n0 = n1
            }
            initialized = outLength
        }
    }

    @inline(__always)
    private func convolve(
        _ x: UnsafeMutableBufferPointer<Float>, _ xOffset: Int, _ h: UnsafeBufferPointer<Float>, _ hOffset: Int
    ) -> Float {
        var acc: Float = 0
        for m in 0..<taps { acc += x[xOffset + m] * h[hOffset + m] }
        return acc
    }

    private func baseOf(_ n: Int) -> Int { n * down / up }

    private func phaseTaps(_ phase: Int) -> [Float] {
        let frac = Double(phase) / Double(up)
        var h = [Double](repeating: 0, count: taps)
        var sum = 0.0
        for m in 0..<taps {
            let d = frac + Double(reach) - Double(m)
            h[m] = kernel(d)
            sum += h[m]
        }
        return h.map { Float($0 / sum) }
    }

    private func kernel(_ d: Double) -> Double {
        let ad = abs(d)
        if ad >= halfWidth { return 0 }
        let x = 2.0 * cutoff * d
        let sinc = x == 0 ? 1.0 : sin(Double.pi * x) / (Double.pi * x)
        let r = ad / halfWidth
        return 2.0 * cutoff * sinc * Self.besselI0(beta * (1.0 - r * r).squareRoot()) / i0Beta
    }

    private static func gcd(_ a: Int, _ b: Int) -> Int { b == 0 ? a : gcd(b, a % b) }

    private static func besselI0(_ x: Double) -> Double {
        var sum = 1.0
        var term = 1.0
        let q = x * x / 4.0
        var k = 1
        while term > 1e-12 * sum {
            term *= q / (Double(k) * Double(k))
            sum += term
            k += 1
        }
        return sum
    }
}
