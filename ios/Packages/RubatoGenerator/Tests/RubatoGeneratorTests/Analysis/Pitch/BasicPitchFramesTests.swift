import Testing

@testable import RubatoGenerator

struct BasicPitchFramesTests {
    @Test func constantsMatchOfficialInference() {
        #expect(BasicPitchFrames.windowSamples == 43_844)
        #expect(BasicPitchFrames.framesPerWindow == 172)
        #expect(BasicPitchFrames.overlapSamples == 7_680)
        #expect(BasicPitchFrames.hopSamples == 36_164)
        #expect(BasicPitchFrames.leadPadding == 3_840)
        #expect(BasicPitchFrames.keptFramesPerWindow == 142)
    }

    @Test func ninetySecondsKeepsTheEnd() {
        let length = 90 * 22_050
        #expect(BasicPitchFrames.windowCount(length) == 55)
        #expect(BasicPitchFrames.frameCount(length) == 7_792)
        #expect(length * 86 / 22_050 == 7_740)
        let lastSec = BasicPitchFrames.frameTimeSec(7_791)
        #expect(lastSec > 89.9 && lastSec < 90.0)
    }

    @Test func windowCountCoversPaddedAudio() {
        #expect(BasicPitchFrames.windowCount(0) == 0)
        #expect(BasicPitchFrames.windowCount(1) == 1)
        #expect(BasicPitchFrames.windowCount(36_164 - 3_840) == 1)
        #expect(BasicPitchFrames.windowCount(36_164 - 3_840 + 1) == 2)
        for length in [1, 22_050, 36_164, 100_000, 22_050 * 300] {
            #expect(BasicPitchFrames.windowCount(length) * 142 >= BasicPitchFrames.frameCount(length))
        }
    }

    @Test func firstWindowIsPaddedAndLaterWindowsHop() {
        let audio = (0..<80_000).map(Float.init)
        var window = [Float](repeating: 0, count: BasicPitchFrames.windowSamples)
        BasicPitchFrames.fillWindow(audio, index: 0, dest: &window)
        #expect(window[..<3_840].allSatisfy { $0 == 0 })
        #expect(window[3_840] == 0)
        #expect(window[3_841] == 1)
        #expect(window[43_843] == Float(43_844 - 3_840 - 1))

        BasicPitchFrames.fillWindow(audio, index: 1, dest: &window)
        #expect(window[0] == Float(36_164 - 3_840))

        BasicPitchFrames.fillWindow(audio, index: 2, dest: &window)
        let start = 2 * 36_164 - 3_840
        #expect(window[0] == Float(start))
        #expect(window[79_999 - start] == 79_999)
        #expect(window[80_000 - start] == 0)
        #expect(window.count == BasicPitchFrames.windowSamples)
    }

    @Test func frameTimeUsesWindowAndOffset() {
        func near(_ frame: Int, _ samples: Int) -> Bool {
            abs(BasicPitchFrames.frameTimeSec(frame) - Double(samples) / 22_050.0) <= 1e-12
        }
        #expect(near(0, 0))
        #expect(near(1, 256))
        #expect(near(141, 156 * 256 - 3_840))
        #expect(near(142, 36_164))
        #expect(near(3 * 142 + 10, 3 * 36_164 + 10 * 256))
    }

    @Test func stitcherDropsOverlapAndTrimsToFrameCount() {
        var stitcher = BasicPitchStitcher(audioLength: 50_000)
        #expect(stitcher.windowCount == 2)
        #expect(stitcher.frameCount == Int(50_000.0 / 36_164 * 142))
        for w in 0..<stitcher.windowCount {
            var note = [Float](repeating: 0, count: 172 * 88)
            var onset = note
            for t in 0..<172 {
                note[t * 88] = Float(w * 1000 + t)
                onset[t * 88 + 1] = Float(w * 1000 + t)
            }
            stitcher.put(window: w, note: note, onset: onset)
        }
        let out = stitcher.result()
        for n in 0..<out.frameCount {
            let expected = Float(n / 142 * 1000 + n % 142 + 15)
            #expect(out.frames[n * 88] == expected, "frame \(n)")
            #expect(out.onsets[n * 88 + 1] == expected, "onset \(n)")
        }
    }
}
