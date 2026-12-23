import Foundation
import Testing

@testable import RubatoGenerator

@Suite(.timeLimit(.minutes(5)))
struct SignalAnalyzerTests {
    @Test func stereo44100DrumLoop() {
        let (drums, beatsTrue, isDownbeat) = Synth.drumLoop(120.0, 20.0, startSec: 0.6, firstBeatInBar: 2, sr: 44_100)
        let result = SignalAnalyzer().analyze(Synth.toPcm16Stereo(drums), channels: 2, sampleRate: 44_100)

        #expect(result.audio.count == 20 * 22_050)
        #expect(result.sampleRate == 22_050)
        let grid = result.beats
        #expect(!grid.variable)
        #expect(abs(grid.bpm - 120.0) <= 1.2)
        for b in grid.beatTimesSec { #expect(nearestDistance(beatsTrue, b) <= 0.01) }
        #expect(grid.beatTimesSec.count >= beatsTrue.count - 2)
        let downTrue = zip(beatsTrue, isDownbeat).filter(\.1).map(\.0)
        for i in grid.downbeatIndices { #expect(nearestDistance(downTrue, grid.beatTimesSec[i]) <= 0.01) }

        let full = result.onsets.onsets(.full).map(\.timeSec)
        for t in beatsTrue { #expect(nearestDistance(full, t) <= 0.005, "onset at \(t)") }
        let low = result.onsets.onsets(.low).map(\.timeSec)
        for t in downTrue { #expect(nearestDistance(low, t) <= 0.005, "low onset at \(t)") }
    }

    /// Run with `RUBATO_BENCH=1 swift test -c release -Xswiftc -enable-testing --filter benchmark90Seconds`.
    @Test(.enabled(if: ProcessInfo.processInfo.environment["RUBATO_BENCH"] == "1"))
    func benchmark90Seconds() throws {
        let sr = 44_100
        var (drums, _, _) = Synth.drumLoop(124.0, 90.0, sr: sr)
        for i in 0..<180 {
            Synth.addToneBurst(
                &drums, [220.0, 277.2, 329.6, 440.0][i % 4], 0.5 + Double(i) * 0.48, 0.4, amp: 0.15, sr: sr)
        }
        let noise = Synth.whiteNoise(drums.count, 0.01, seed: 9)
        for i in drums.indices { drums[i] += noise[i] }
        let pcm = Synth.toPcm16Stereo(drums, drums.map { $0 * 0.8 })

        let clock = ContinuousClock()
        var rows: [String: [Double]] = [:]
        func timed<T>(_ name: String, _ body: () throws -> T) rethrows -> T {
            let start = clock.now
            let value = try body()
            rows[name, default: []].append((clock.now - start) / .milliseconds(1))
            return value
        }
        for _ in 0..<7 {
            let audio = timed("1 resample + downmix") { AnalysisAudio.fromPcm16(pcm, channels: 2, sampleRate: sr) }
            let onsets = timed("2 SuperFlux") { SuperFlux().analyze(audio) }
            let beats = timed("3 tempo + beats") { BeatTracker().track(onsets) }
            let input = AnalysisInput.of(SignalAnalysis(audio: audio, onsets: onsets, beats: beats))
            _ = try timed("4 chart") { try ChartGenerator.generate(input, rangeStartMs: 0, rangeEndMs: 86_000) }
        }
        for name in rows.keys.sorted() { print("bench \(name): \(rows[name]!.sorted()[3]) ms") }
    }
}
