import Foundation
import Testing

@testable import RubatoGenerator

struct VoiceSmootherTests {
    private struct Label: Equatable {
        let vocal: Bool
        let ms: Int
        init(_ vocal: Bool, _ ms: Int) {
            self.vocal = vocal
            self.ms = ms
        }
    }

    private func segments(
        _ scores: [Float], _ durationMs: Int, _ params: VoiceSmoothing = VoiceSmoothing()
    ) -> [VoiceSegment] {
        VoiceSmoother.segments(scores, hopMs: 975.0, durationMs: durationMs, params: params)
    }

    private func labels(_ scores: [Float], _ durationMs: Int, _ params: VoiceSmoothing = VoiceSmoothing()) -> [Label] {
        segments(scores, durationMs, params).map { Label($0.vocal, $0.endMs - $0.startMs) }
    }

    @Test func steadyRunsBecomeSegmentsCoveringWholeDuration() throws {
        let segments = segments([0.05, 0.05, 0.05, 0.6, 0.5, 0.7, 0.4, 0.02, 0.02, 0.02], 9_500)
        try #require(segments.count == 3)
        #expect(segments[0] == VoiceSegment(startMs: 0, endMs: 2_925, vocal: false, confidence: 0.95))
        #expect(segments[1].startMs == 2_925)
        #expect(segments[1].endMs == 6_825)
        #expect(segments[1].vocal)
        #expect(abs(segments[1].confidence - (0.6 + 0.5 + 0.7 + 0.4) / 4) <= 1e-6)
        #expect(segments[2] == VoiceSegment(startMs: 6_825, endMs: 9_500, vocal: false, confidence: 0.98))
    }

    @Test func singleWindowBlipsAreMerged() {
        #expect(labels([0.6, 0.6, 0.6, 0.05, 0.6, 0.6, 0.6, 0.6, 0.3, 0.6], 9_750) == [Label(true, 9_750)])
        #expect(labels([0, 0, 0, 0.9, 0, 0, 0], 6_825) == [Label(false, 6_825)])
    }

    @Test func twoWindowRunsSurvive() {
        #expect(
            labels([0, 0, 0, 0.5, 0.5, 0, 0, 0], 7_800) == [Label(false, 2_925), Label(true, 1_950), Label(false, 2_925)])
    }

    @Test func shortestRunIsFlippedFirst() {
        #expect(labels([0.5, 0.5, 0.5, 0, 0.5, 0.5, 0, 0.5, 0.5, 0.5], 9_750) == [Label(true, 9_750)])
        #expect(labels([0.5, 0, 0, 0, 0], 4_875) == [Label(false, 4_875)])
    }

    @Test func customThresholdAndMinimum() {
        let s: [Float] = [0.1, 0.1, 0.3, 0.1, 0.1]
        #expect(labels(s, 4_875) == [Label(false, 4_875)])
        #expect(
            labels(s, 4_875, VoiceSmoothing(threshold: 0.25, minSegmentMs: 0))
                == [Label(false, 1_950), Label(true, 975), Label(false, 1_950)])
    }

    @Test func allShortStaysOneSegment() {
        #expect(segments([0.9], 400) == [VoiceSegment(startMs: 0, endMs: 400, vocal: true, confidence: 0.9)])
        #expect(segments([], 1_000).isEmpty)
        #expect(segments([0.9], 0).isEmpty)
    }

    @Test func yamnetWindowsAndVocalScore() {
        #expect(YamnetVoice.windowCount(0) == 0)
        #expect(YamnetVoice.windowCount(1) == 1)
        #expect(YamnetVoice.windowCount(15_600) == 1)
        #expect(YamnetVoice.windowCount(15_601) == 2)
        #expect(YamnetVoice.windowCount(90 * 16_000) == 93)
        #expect(YamnetVoice.windowStartMs(1) == 975)
        #expect(YamnetVoice.windowStartMs(1, hop: 7_680) == 480)

        let audio = (0..<20_000).map(Float.init)
        var dest = [Float](repeating: 0, count: YamnetVoice.windowSamples)
        YamnetVoice.fillWindow(audio, index: 1, dest: &dest)
        #expect(dest[0] == 15_600)
        #expect(dest[4_399] == 19_999)
        #expect(dest[4_400] == 0)
        #expect(dest.count == YamnetVoice.windowSamples)

        var classScores = [Float](repeating: 0, count: YamnetVoice.classCount)
        classScores[0] = 0.9
        classScores[132] = 0.95
        #expect(YamnetVoice.vocalScore(classScores) == 0)
        classScores[31] = 0.4
        classScores[249] = 0.3
        #expect(YamnetVoice.vocalScore(classScores) == 0.4)
    }

    @Test func resamplesAnalysisAudioTo16k() {
        let sr = 22_050
        let audio = (0..<2 * sr).map { Float(0.5 * sin(2 * Double.pi * 440.0 * Double($0) / Double(sr))) }
        let out = YamnetVoice.resample(audio)
        #expect(out.count == 32_000)
        let crossings = (1_000..<31_000).count { (out[$0 - 1] < 0) != (out[$0] < 0) }
        #expect(abs(Double(crossings) - 1_650.0) <= 3.0)
    }
}
