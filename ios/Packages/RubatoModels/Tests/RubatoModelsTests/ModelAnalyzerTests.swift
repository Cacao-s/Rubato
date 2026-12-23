import CoreML
import RubatoCore
import RubatoGenerator
import Testing

@testable import RubatoModels

@Suite(.serialized)
struct ModelAnalyzerTests {
    static let units: [MLComputeUnits] = [.cpuOnly, .all]

    @Test(arguments: units)
    func basicPitchFindsA4(computeUnits: MLComputeUnits) throws {
        var audio = [Float](repeating: 0, count: 2 * sampleRate)
        addSine(&audio, freq: 440, startSec: 0.25, durSec: 1)
        let result = try ModelAnalyzer(computeUnits: computeUnits).analyze(audio)
        #expect(result.problems.isEmpty)

        let a4 = result.notes.filter { abs($0.midi - 69) <= 1 }
        let longest = try #require(a4.max { $0.endMs - $0.startMs < $1.endMs - $1.startMs })
        #expect(longest.midi == 69)
        #expect(abs(longest.startMs - 250) <= 60)
        #expect(abs(longest.endMs - 1_250) <= 120)

        #expect(result.voice.first?.startMs == 0)
        #expect(result.voice.last?.endMs == 2_000)
        #expect(result.voice.allSatisfy { !$0.vocal })
    }

    @Test(arguments: units)
    func silenceHasNoNotesAndNoVoice(computeUnits: MLComputeUnits) throws {
        let audio = [Float](repeating: 0, count: 5 * sampleRate)
        let result = try ModelAnalyzer(computeUnits: computeUnits).analyze(audio)
        #expect(result.problems.isEmpty)
        #expect(result.notes.isEmpty)
        #expect(result.voice == [VoiceSegment(startMs: 0, endMs: 5_000, vocal: false, confidence: 1)])
    }

    @Test(arguments: units)
    func ninetySecondsTiming(computeUnits: MLComputeUnits) throws {
        let audio = melody(90, seed: 3)
        var progress: [Float] = []
        let result = try ModelAnalyzer(computeUnits: computeUnits).analyze(audio, onProgress: { progress.append($0) })
        print("90s computeUnits=\(computeUnits.rawValue) \(result.timing) notes=\(result.notes.count)")
        #expect(result.problems.isEmpty)
        #expect(result.timing.basicPitchWindows == 55)
        #expect(result.notes.count > 50)
        #expect(result.voice.last?.endMs == 90_000)
        #expect(progress.last == 1)
        #expect(zip(progress, progress.dropFirst()).allSatisfy { $0 <= $1 })
    }

    @Test func sameInputSameResult() throws {
        let audio = melody(12, seed: 5)
        let first = try ModelAnalyzer().analyze(audio)
        let second = try ModelAnalyzer().analyze(audio)
        #expect(!first.notes.isEmpty)
        #expect(first.notes == second.notes)
        #expect(first.voice == second.voice)
    }

    @Test func decodedPcmGivesTheSameNotesAsItsAnalysisAudio() throws {
        let samples = melody(6, seed: 7).flatMap { value in
            let sample = Int16((value * 32_767).rounded())
            return [sample, sample]
        }
        let pcm = DecodedPcm(sampleRate: sampleRate, startFrame: 0, samples: samples)
        let audio = AnalysisAudio.fromPcm16(samples, channels: 2, sampleRate: sampleRate)
        let fromPcm = try ModelAnalyzer().analyze(pcm)
        #expect(!fromPcm.notes.isEmpty)
        #expect(try fromPcm.notes == ModelAnalyzer().analyze(audio).notes)
    }

    @Test func missingModelsGiveEmptyResults() throws {
        let analyzer = ModelAnalyzer(basicPitchAsset: "Missing", yamnetAsset: "Missing2")
        let result = try analyzer.analyze(melody(3, seed: 1))
        #expect(result.notes.isEmpty)
        #expect(result.voice.isEmpty)
        #expect(result.problems.count == 2)
    }

    @Test func cancelStopsBeforeNextWindow() {
        var calls = 0
        #expect(throws: CancellationError.self) {
            try ModelAnalyzer().analyze(melody(30, seed: 2), onProgress: { _ in calls += 1 }, isCancelled: { calls >= 3 })
        }
        #expect(calls == 3)
    }

    @Test func emptyAudioGivesEmptyResults() throws {
        let result = try ModelAnalyzer().analyze([Float]())
        #expect(result.problems.isEmpty)
        #expect(result.notes.isEmpty)
        #expect(result.voice.isEmpty)
    }
}
