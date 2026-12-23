import Foundation
import RubatoCore

public enum OnsetBand: Int, CaseIterable, Sendable {
    case full
    case low
    case mid
    case high

    public var ordinal: Int { rawValue }
}

public struct Onset: Equatable, Sendable {
    public var frame: Int
    public var timeSec: Double
    public var strength: Float
    public var band: OnsetBand

    public init(frame: Int, timeSec: Double, strength: Float, band: OnsetBand) {
        self.frame = frame
        self.timeSec = timeSec
        self.strength = strength
        self.band = band
    }

    public var timeMs: Int { (timeSec * 1000.0).roundToInt() }
}

public struct OnsetAnalysis: Sendable {
    public let frameRate: Double
    public let timeOffsetSec: Double
    private let envelopes: [[Float]]
    public let onsets: [Onset]

    init(frameRate: Double, timeOffsetSec: Double, envelopes: [[Float]], onsets: [Onset]) {
        precondition(envelopes.count == OnsetBand.allCases.count)
        self.frameRate = frameRate
        self.timeOffsetSec = timeOffsetSec
        self.envelopes = envelopes
        self.onsets = onsets
    }

    public var frameCount: Int { envelopes[OnsetBand.full.ordinal].count }

    public func envelope(_ band: OnsetBand) -> [Float] { envelopes[band.ordinal] }

    public func onsets(_ band: OnsetBand) -> [Onset] { onsets.filter { $0.band == band } }

    public func frameTimeSec(_ frame: Int) -> Double { Double(frame) / frameRate + timeOffsetSec }
}

public struct SuperFluxConfig: Equatable, Sendable {
    public var frameSize: Int
    public var frameRate: Double
    public var bandsPerOctave: Int
    public var minFreq: Double
    public var maxFreq: Double
    public var lowBandMaxHz: Double
    public var midBandMaxHz: Double
    public var maxFilterBands: Int
    public var magnitudeScale: Float
    public var threshold: Float
    public var preAvgSec: Double
    public var preMaxSec: Double
    public var postMaxSec: Double
    public var combineSec: Double
    public var timeOffsetSec: Double

    public init(
        frameSize: Int = 1024, frameRate: Double = 200.0, bandsPerOctave: Int = 24,
        minFreq: Double = 30.0, maxFreq: Double = 17_000.0,
        lowBandMaxHz: Double = 150.0, midBandMaxHz: Double = 5_000.0,
        maxFilterBands: Int = 3, magnitudeScale: Float = 2, threshold: Float = 1.1,
        preAvgSec: Double = 0.15, preMaxSec: Double = 0.01, postMaxSec: Double = 0.05,
        combineSec: Double = 0.03, timeOffsetSec: Double = 0.0075
    ) {
        self.frameSize = frameSize
        self.frameRate = frameRate
        self.bandsPerOctave = bandsPerOctave
        self.minFreq = minFreq
        self.maxFreq = maxFreq
        self.lowBandMaxHz = lowBandMaxHz
        self.midBandMaxHz = midBandMaxHz
        self.maxFilterBands = maxFilterBands
        self.magnitudeScale = magnitudeScale
        self.threshold = threshold
        self.preAvgSec = preAvgSec
        self.preMaxSec = preMaxSec
        self.postMaxSec = postMaxSec
        self.combineSec = combineSec
        self.timeOffsetSec = timeOffsetSec
    }
}

public struct SuperFlux: Sendable {
    public let config: SuperFluxConfig

    public init(_ config: SuperFluxConfig = SuperFluxConfig()) { self.config = config }

    public func analyze(_ samples: [Float], sampleRate: Int = AnalysisAudio.sampleRate) -> OnsetAnalysis {
        let n = config.frameSize
        let hop = Double(sampleRate) / config.frameRate
        let frames = (Double(samples.count) / hop).rounded(.up).toInt()
        let window = (0..<n).map { Float(0.5 - 0.5 * cos(2.0 * Double.pi * Double($0) / Double(n - 1))) }
        let diffFrames = diffFrames(window, hop)
        let bank = LogFilterbank(
            numBins: n / 2, binHz: Double(sampleRate) / Double(n), bandsPerOctave: config.bandsPerOctave,
            minFreq: config.minFreq, maxFreq: min(config.maxFreq, Double(sampleRate) / 2.0))
        let bands = bank.size
        let group = bank.centerHz.map { hz -> OnsetBand in
            if hz < config.lowBandMaxHz { return .low }
            return hz < config.midBandMaxHz ? .mid : .high
        }

        let fft = Radix2RealFft(n)
        var frame = [Float](repeating: 0, count: n)
        var re = [Float](repeating: 0, count: n / 2 + 1)
        var im = [Float](repeating: 0, count: n / 2 + 1)
        var magnitude = [Float](repeating: 0, count: n / 2)
        var current = [Float](repeating: 0, count: bands)
        var history = [Float](repeating: 0, count: diffFrames * bands)
        var curves = [[Float]](repeating: [Float](repeating: 0, count: frames), count: OnsetBand.allCases.count)
        let radius = config.maxFilterBands / 2

        for k in 0..<frames {
            let start = (Double(k) * hop).rounded(.down).toInt() - n / 2
            for i in 0..<n {
                let idx = start + i
                frame[i] = idx >= 0 && idx < samples.count ? samples[idx] * window[i] : 0
            }
            fft.forward(frame, re: &re, im: &im)
            for b in 0..<n / 2 {
                magnitude[b] = (re[b] * re[b] + im[b] * im[b]).squareRoot() * config.magnitudeScale
            }
            bank.apply(magnitude, &current)
            for b in 0..<bands { current[b] = Float(log10(Double(current[b] + 1))) }

            let previous = (k % diffFrames) * bands
            var low: Float = 0
            var mid: Float = 0
            var high: Float = 0
            for b in 0..<bands {
                let d = current[b] - history[previous + b]
                if d > 0 {
                    switch group[b] {
                    case .low: low += d
                    case .mid: mid += d
                    default: high += d
                    }
                }
            }
            curves[OnsetBand.low.ordinal][k] = low
            curves[OnsetBand.mid.ordinal][k] = mid
            curves[OnsetBand.high.ordinal][k] = high
            curves[OnsetBand.full.ordinal][k] = low + mid + high

            for b in 0..<bands {
                var m = current[b]
                for j in max(0, b - radius)...min(bands - 1, b + radius) where current[j] > m { m = current[j] }
                history[previous + b] = m
            }
        }

        let fps = config.frameRate
        let picker = PeakPicker(
            threshold: config.threshold,
            preAvg: (config.preAvgSec * fps).roundToInt(),
            preMax: (config.preMaxSec * fps).roundToInt(),
            postMax: (config.postMaxSec * fps).roundToInt(),
            combineSec: config.combineSec, frameRate: fps)
        var onsets: [Onset] = []
        for band in OnsetBand.allCases {
            let curve = curves[band.ordinal]
            for f in picker.pick(curve) {
                onsets.append(
                    Onset(frame: f, timeSec: Double(f) / fps + config.timeOffsetSec, strength: curve[f], band: band))
            }
        }
        onsets = onsets.stableSorted { ($0.frame, $0.band.ordinal) < ($1.frame, $1.band.ordinal) }
        return OnsetAnalysis(frameRate: fps, timeOffsetSec: config.timeOffsetSec, envelopes: curves, onsets: onsets)
    }

    private func diffFrames(_ window: [Float], _ hop: Double) -> Int {
        let firstAbove = window.firstIndex { $0 > 0.5 } ?? -1
        let diffSamples = window.count / 2 - firstAbove
        return max(1, (Double(diffSamples) / hop).roundToInt())
    }
}

struct LogFilterbank {
    private let starts: [Int]
    private let weights: [Float]
    private let offsets: [Int]
    let centerHz: [Double]
    let size: Int

    init(numBins: Int, binHz: Double, bandsPerOctave: Int, minFreq: Double, maxFreq: Double) {
        let factor = pow(2.0, 1.0 / Double(bandsPerOctave))
        var freqs: [Double] = []
        var f = 440.0
        freqs.append(f)
        while f <= maxFreq {
            f *= factor
            freqs.append(f)
        }
        f = 440.0
        while f >= minFreq {
            f /= factor
            freqs.append(f)
        }
        let bins = Set(freqs.map { ($0 / binHz).rounded(.toNearestOrEven).toInt() }).sorted().filter { $0 < numBins }
        size = bins.count - 2
        precondition(size >= 3, "filterbank needs at least 3 bands")
        var starts: [Int] = []
        var weights: [Float] = []
        var offsets = [0]
        var centerHz: [Double] = []
        for b in 0..<size {
            let start = bins[b]
            let mid = bins[b + 1]
            let stop = bins[b + 2]
            starts.append(start)
            centerHz.append(Double(mid) * binHz)
            for bin in start..<stop {
                weights.append(
                    bin < mid ? Float(bin - start) / Float(mid - start) : 1 - Float(bin - mid) / Float(stop - mid))
            }
            offsets.append(weights.count)
        }
        self.starts = starts
        self.weights = weights
        self.offsets = offsets
        self.centerHz = centerHz
    }

    func apply(_ magnitude: [Float], _ out: inout [Float]) {
        for b in 0..<size {
            let from = offsets[b]
            let s = starts[b]
            var acc: Float = 0
            for i in 0..<offsets[b + 1] - from { acc += weights[from + i] * magnitude[s + i] }
            out[b] = acc
        }
    }
}

struct PeakPicker {
    let threshold: Float
    let preAvg: Int
    let preMax: Int
    let postMax: Int
    let combineSec: Double
    let frameRate: Double

    func pick(_ x: [Float]) -> [Int] {
        let n = x.count
        let avgLength = preAvg + 1
        var result: [Int] = []
        var runningSum = 0.0
        for i in 0..<n {
            runningSum += Double(x[i])
            if i - avgLength >= 0 { runningSum -= Double(x[i - avgLength]) }
            let v = x[i]
            if v <= 0 { continue }
            if (max(0, i - preMax)...min(n - 1, i + postMax)).contains(where: { x[$0] > v }) { continue }
            let mean = runningSum / Double(avgLength)
            if Double(v) < mean + Double(threshold) { continue }
            if let last = result.last, Double(i - last) / frameRate <= combineSec { continue }
            result.append(i)
        }
        return result
    }
}
