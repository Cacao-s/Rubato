import Foundation
import Testing

@testable import RubatoGenerator

@Suite(.timeLimit(.minutes(2)))
struct BeatTrackerTests {
    private let superFlux = SuperFlux()
    private let tracker = BeatTracker()

    @Test(arguments: [90.0, 120.0, 128.0, 150.0, 174.0])
    func steadyClickTracks(bpm: Double) {
        let (audio, clicks) = Synth.clickTrack(bpm, 30.0)
        let grid = tracker.track(superFlux.analyze(audio))
        let beats = grid.beatTimesSec
        #expect(!grid.variable)
        #expect(abs(grid.bpm - bpm) <= bpm * 0.01)
        #expect(beats.map { nearestDistance(clicks, $0) }.max()! * 1000.0 <= 10.0)
        #expect(beats.count >= clicks.count - 2)
        #expect(beats == beats.sorted())
    }

    @Test(arguments: [100.0, 128.0])
    func drumLoopBeatsAndDownbeats(bpm: Double) {
        let (audio, beatsTrue, isDownbeat) = Synth.drumLoop(bpm, 30.0, firstBeatInBar: 1)
        let grid = tracker.track(superFlux.analyze(audio))
        let beats = grid.beatTimesSec
        #expect(abs(grid.bpm - bpm) <= bpm * 0.01)
        for b in beats { #expect(nearestDistance(beatsTrue, b) <= 0.01) }
        #expect(beats.count >= beatsTrue.count - 2)

        let downTrue = zip(beatsTrue, isDownbeat).filter(\.1).map(\.0)
        let downFound = grid.downbeatIndices.map { beats[$0] }
        #expect(!downFound.isEmpty)
        for d in downFound { #expect(nearestDistance(downTrue, d) <= 0.01) }
    }

    @Test func silenceGivesEmptyGrid() {
        #expect(tracker.track(superFlux.analyze(Synth.silence(10.0))) == .empty)
    }

    @Test func acceleratingTempoIsVariable() {
        let sec = 60.0
        var clicks: [Double] = []
        var t = 0.5
        while t < sec - 0.5 {
            clicks.append(t)
            t += 60.0 / (100.0 + 30.0 * t / sec)
        }
        var audio = Synth.silence(sec)
        for c in clicks { Synth.addClick(&audio, c) }
        let grid = tracker.track(superFlux.analyze(audio))
        let beats = grid.beatTimesSec
        let hit = clicks.count { nearestDistance(beats, $0) <= 0.01 }
        let onClick = beats.count { nearestDistance(clicks, $0) <= 0.01 }
        #expect(grid.variable)
        #expect(Double(hit) >= Double(clicks.count) * 0.95)
        #expect(Double(onClick) >= Double(beats.count) * 0.95)
    }

    @Test func beatTimesInMilliseconds() {
        let grid = BeatGrid(
            bpm: 120.0, tempoEstimate: 120.0, variable: false, beatFrames: [0, 100], beatTimesSec: [0.0075, 0.5124],
            downbeatIndices: [0])
        #expect(grid.beatTimesMs == [8, 512])
    }

    private func meanColumn(_ tempogram: Tempogram) -> [Double] {
        (0..<tempogram.winLength).map { l in
            tempogram.columns.reduce(0.0) { $0 + $1[l] } / Double(tempogram.columns.count)
        }
    }

    @Test func librosaPortOnImpulseTrain() {
        let fps = 100.0
        var env = [Float](repeating: 0, count: 3_000)
        let pulses = Array(stride(from: 25, to: env.count, by: 50))
        for p in pulses { env[p] = 1 }

        let bpms = LibrosaBeat.tempoFrequencies(800, frameRate: fps)
        let prior = LibrosaBeat.logPrior(bpms, startBpm: 120.0, stdBpm: 1.0, maxTempo: 320.0)
        let mean = meanColumn(LibrosaBeat.tempogram(env, winLength: 800, stride: 1))
        #expect(abs(LibrosaBeat.bestTempo(mean, bpms: bpms, logPrior: prior) - 120.0) <= 1e-9)

        func track(_ bpm: [Double], trim: Bool) -> [Int] {
            LibrosaBeat.beatTrack(env, frameRate: fps, bpm: bpm, tightness: 100.0, trim: trim)
        }
        let fixed = track([120.0], trim: true)
        #expect(fixed == Array(pulses.dropFirst()))
        #expect(track([Double](repeating: 120.0, count: env.count), trim: true) == fixed)
        #expect(track([120.0], trim: false) == [24] + pulses.dropFirst())
    }

    @Test func tempoPrior() {
        let bpms = LibrosaBeat.tempoFrequencies(800, frameRate: 100.0)
        #expect(bpms[0] == .infinity)
        #expect(abs(bpms[1] - 6_000.0) <= 1e-9)
        let prior = LibrosaBeat.logPrior(bpms, startBpm: 120.0, stdBpm: 1.0, maxTempo: 320.0)
        #expect(prior[18] == -.infinity)
        let z = log2(6_000.0 / 19 / 120.0)
        #expect(abs(prior[19] - -0.5 * z * z) <= 1e-12)
        #expect(abs(prior[50]) <= 1e-12)

        var env = [Float](repeating: 0, count: 3_000)
        for p in stride(from: 10, to: env.count, by: 25) { env[p] = 1 }
        let mean = meanColumn(LibrosaBeat.tempogram(env, winLength: 800, stride: 10))
        #expect(abs(LibrosaBeat.bestTempo(mean, bpms: bpms, logPrior: prior) - 120.0) <= 1e-9)
    }
}
