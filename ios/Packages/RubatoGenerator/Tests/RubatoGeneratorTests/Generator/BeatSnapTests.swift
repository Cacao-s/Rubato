import RubatoCore
import Testing

@testable import RubatoGenerator

struct BeatSnapTests {
    private let beats: [Int64] = [0, 500, 1_000, 1_600]

    @Test func snapsToQuarterBeatsBetweenDetectedBeats() {
        #expect(BeatSnap.snap(130, beats: beats) == 125)
        #expect(BeatSnap.snap(560, beats: beats) == 500)
        #expect(BeatSnap.snap(1_190, beats: beats) == 1_150)
        #expect(BeatSnap.snap(1_420, beats: beats) == 1_450)
    }

    @Test func otherDivisions() async {
        #expect(BeatSnap.snap(300, beats: beats, division: 2) == 250)
        #expect(BeatSnap.snap(170, beats: beats, division: 3) == 167)
        #expect(BeatSnap.snap(700, beats: beats, division: 1) == 500)
        await #expect(processExitsWith: .failure) {
            _ = BeatSnap.snap(700, beats: [0, 500, 1_000, 1_600], division: 0)
        }
    }

    @Test func extrapolatesOutsideTheGrid() {
        #expect(BeatSnap.snap(-130, beats: beats) == -125)
        #expect(BeatSnap.snap(1_760, beats: beats) == 1_750)
        #expect(BeatSnap.snap(1_234, beats: [1_000]) == 1_234)
    }

    @Test func timingExtension() {
        let timing = Timing(bpm: 120.0, variable: true, beats: beats, bars: [0])
        #expect(timing.snap(390) == 375)
        #expect(timing.snap(390, division: 2) == 500)
    }
}
