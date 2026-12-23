import RubatoCore
import Testing

@testable import RubatoKit

struct PrepareChecksTests {
    private let buds = OutputDevice(kind: .bluetooth, name: "Buds")

    private func alerts(
        hasMusic: Bool = true, calibrated: Bool = true, simultaneous: Int = 2, touchMax: Int? = nil,
        guaranteed: Int = 2, warned: Bool = false, answers: PrepareAnswers = PrepareAnswers()
    ) -> [PrepareAlert] {
        PrepareChecks.alerts(
            hasMusic: hasMusic, output: buds, calibrated: calibrated, simultaneous: simultaneous, touchMax: touchMax,
            guaranteedFingers: guaranteed, alreadyWarned: warned, answers: answers)
    }

    @Test func nothingToWarnGoesStraightToPlay() {
        #expect(alerts().isEmpty)
    }

    @Test func missingMusicWarnsUntilAccepted() {
        #expect(alerts(hasMusic: false) == [.missingMusic])
        #expect(alerts(hasMusic: false, answers: PrepareAnswers(missingMusicAccepted: true)).isEmpty)
    }

    @Test func noMusicSkipsCalibrationWarning() {
        #expect(!alerts(hasMusic: false, calibrated: false).contains(.uncalibrated(device: buds)))
    }

    @Test func uncalibratedDeviceWarnsUnlessSkipped() {
        #expect(alerts(calibrated: false) == [.uncalibrated(device: buds)])
        #expect(alerts(calibrated: false, answers: PrepareAnswers(calibrationSkipped: true)).isEmpty)
    }

    @Test func touchLimitUsesTestedFingersThenGuaranteed() {
        #expect(
            alerts(simultaneous: 7, touchMax: 5) == [.touchLimit(simultaneous: 7, fingers: 5, guaranteed: 2)])
        #expect(alerts(simultaneous: 5, touchMax: 5).isEmpty)
        #expect(alerts(simultaneous: 3) == [.touchLimit(simultaneous: 3, fingers: nil, guaranteed: 2)])
        #expect(alerts(simultaneous: 3, guaranteed: 5).isEmpty)
    }

    @Test func touchLimitNotRepeatedOnceWarned() {
        #expect(alerts(simultaneous: 7, touchMax: 5, warned: true).isEmpty)
        #expect(alerts(simultaneous: 7, touchMax: 5, answers: PrepareAnswers(touchAccepted: true)).isEmpty)
    }

    @Test func songMatchComparesTitleOnlyWhenBothHaveTags() {
        func check(_ old: String?, _ oldMs: Int64, _ new: String?, _ newMs: Int64) -> SongMismatch? {
            SongMatch.check(oldTitle: old, oldDurationMs: oldMs, newTagTitle: new, newDurationMs: newMs)
        }
        #expect(check(" Song A ", 200_000, "song a", 200_500) == nil)
        #expect(check("Song A", 200_000, "Song A (Live)", 200_000)?.titleDiffers == true)
        #expect(check("Song A", 200_000, nil, 200_000) == nil)
        #expect(check(nil, 200_000, "X", 260_000)?.durationDiffers == true)
    }
}
