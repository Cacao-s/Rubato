import Foundation
import RubatoCore

public struct BeatGrid: Equatable, Sendable {
    public var bpm: Double
    public var tempoEstimate: Double
    public var variable: Bool
    public var beatFrames: [Int]
    public var beatTimesSec: [Double]
    public var downbeatIndices: [Int]

    public init(
        bpm: Double, tempoEstimate: Double, variable: Bool,
        beatFrames: [Int], beatTimesSec: [Double], downbeatIndices: [Int]
    ) {
        self.bpm = bpm
        self.tempoEstimate = tempoEstimate
        self.variable = variable
        self.beatFrames = beatFrames
        self.beatTimesSec = beatTimesSec
        self.downbeatIndices = downbeatIndices
    }

    public var beatTimesMs: [Int] { beatTimesSec.map { ($0 * 1000.0).roundToInt() } }

    public static let empty = BeatGrid(
        bpm: 0, tempoEstimate: 0, variable: false, beatFrames: [], beatTimesSec: [], downbeatIndices: [])
}

public struct BeatTrackerConfig: Equatable, Sendable {
    public var startBpm: Double
    public var tightness: Double
    public var variableTempoRatio: Double
    public var beatsPerBar: Int

    public init(
        startBpm: Double = 120.0, tightness: Double = 100.0, variableTempoRatio: Double = 0.04, beatsPerBar: Int = 4
    ) {
        self.startBpm = startBpm
        self.tightness = tightness
        self.variableTempoRatio = variableTempoRatio
        self.beatsPerBar = beatsPerBar
    }
}

public struct BeatTracker: Sendable {
    public let config: BeatTrackerConfig

    private static let acSizeSec = 8.0
    private static let stdBpm = 1.0
    private static let maxTempo = 320.0
    private static let tempogramStrideSec = 0.1
    private static let minEnergyRatio = 0.1
    private static let localMedianSec = 1.5
    private static let downbeatReach = 2
    private static let sqrt2 = 2.0.squareRoot()

    public init(_ config: BeatTrackerConfig = BeatTrackerConfig()) { self.config = config }

    public func track(_ onsets: OnsetAnalysis) -> BeatGrid {
        track(
            envelope: onsets.envelope(.full), frameRate: onsets.frameRate,
            timeOffsetSec: onsets.timeOffsetSec, downbeatEnvelope: onsets.envelope(.low))
    }

    public func track(
        envelope: [Float], frameRate: Double, timeOffsetSec: Double = 0, downbeatEnvelope: [Float]? = nil
    ) -> BeatGrid {
        if envelope.allSatisfy({ $0 == 0 }) { return .empty }

        let winLength = (Self.acSizeSec * frameRate).toInt()
        let stride = max(1, (Self.tempogramStrideSec * frameRate).roundToInt())
        let tempogram = LibrosaBeat.tempogram(envelope, winLength: winLength, stride: stride)
        let bpms = LibrosaBeat.tempoFrequencies(winLength, frameRate: frameRate)
        let prior = LibrosaBeat.logPrior(
            bpms, startBpm: config.startBpm, stdBpm: Self.stdBpm, maxTempo: Self.maxTempo)

        var mean = [Double](repeating: 0, count: winLength)
        for col in tempogram.columns { for l in 0..<winLength { mean[l] += col[l] } }
        for l in 0..<winLength { mean[l] /= Double(tempogram.columns.count) }
        let globalTempo = LibrosaBeat.bestTempo(mean, bpms: bpms, logPrior: prior)

        let local = localTempo(tempogram, bpms, prior, globalTempo, columnsPerSec: frameRate / Double(stride))
        let variable = local.contains { abs($0 / globalTempo - 1.0) > config.variableTempoRatio }
        let bpmPerFrame =
            variable
            ? envelope.indices.map { local[min(local.count - 1, (Double($0) / Double(stride)).roundToInt())] }
            : [globalTempo]
        let frames = LibrosaBeat.beatTrack(
            envelope, frameRate: frameRate, bpm: bpmPerFrame, tightness: config.tightness, trim: true)
        let times = frames.map { Double($0) / frameRate + timeOffsetSec }
        return BeatGrid(
            bpm: representativeBpm(times, fallback: globalTempo),
            tempoEstimate: globalTempo,
            variable: variable,
            beatFrames: frames,
            beatTimesSec: times,
            downbeatIndices: downbeats(frames, low: downbeatEnvelope ?? envelope, full: envelope))
    }

    private func localTempo(
        _ tempogram: Tempogram, _ bpms: [Double], _ prior: [Double], _ globalTempo: Double, columnsPerSec: Double
    ) -> [Double] {
        let energies = tempogram.energy.sorted()
        let medianEnergy = energies[energies.count / 2]
        let folded = tempogram.columns.indices.map { c -> Double in
            if tempogram.energy[c] < Self.minEnergyRatio * medianEnergy { return globalTempo }
            var ratio = LibrosaBeat.bestTempo(tempogram.columns[c], bpms: bpms, logPrior: prior) / globalTempo
            while ratio > Self.sqrt2 { ratio /= 2.0 }
            while ratio < 1.0 / Self.sqrt2 { ratio *= 2.0 }
            return globalTempo * ratio
        }
        let radius = (Self.localMedianSec * columnsPerSec).roundToInt()
        return folded.indices.map { c in
            let window = folded[max(0, c - radius)...min(folded.count - 1, c + radius)].sorted()
            return window[window.count / 2]
        }
    }

    private func representativeBpm(_ times: [Double], fallback: Double) -> Double {
        if times.count < 2 { return fallback }
        let span = times.count >= 5 ? 4 : 1
        let periods = (0..<times.count - span).map { (times[$0 + span] - times[$0]) / Double(span) }.sorted()
        let half = periods.count / 2
        let median = periods.count % 2 == 1 ? periods[half] : 0.5 * (periods[half - 1] + periods[half])
        return 60.0 / median
    }

    private func downbeats(_ frames: [Int], low: [Float], full: [Float]) -> [Int] {
        let perBar = config.beatsPerBar
        if frames.isEmpty || perBar < 1 { return [] }
        var sums = phaseSums(frames, low, perBar)
        if sums.allSatisfy({ $0 == 0 }) { sums = phaseSums(frames, full, perBar) }
        var best = 0
        for p in 1..<max(1, perBar) where sums[p] > sums[best] { best = p }
        return Array(Swift.stride(from: best, to: frames.count, by: perBar))
    }

    private func phaseSums(_ frames: [Int], _ envelope: [Float], _ perBar: Int) -> [Double] {
        var sums = [Double](repeating: 0, count: perBar)
        for (i, f) in frames.enumerated() {
            var peak: Float = 0
            for j in max(0, f - Self.downbeatReach)...min(envelope.count - 1, f + Self.downbeatReach) {
                peak = max(peak, envelope[j])
            }
            sums[i % perBar] += Double(peak)
        }
        return sums
    }
}
