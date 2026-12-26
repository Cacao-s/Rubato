import Testing

@testable import RubatoCore

@Suite struct PlayLayoutTests {
    private func fit(_ w: Int, _ h: Int) -> PlayLayout { PlayLayout.fit(surfaceWidth: w, surfaceHeight: h) }

    @Test func widePhoneKeepsSixteenByNineAndCentersHorizontally() {
        let layout = fit(2400, 1080)
        #expect(close(layout.width, 1920, 0.01))
        #expect(close(layout.height, 1080, 0.01))
        #expect(close(layout.left, 240, 0.01))
        #expect(close(layout.top, 0, 0.01))
    }

    @Test func tabletKeepsSixteenByNineAndCentersVertically() {
        let layout = fit(2560, 1600)
        #expect(close(layout.width, 2560, 0.01))
        #expect(close(layout.height, 1440, 0.01))
        #expect(close(layout.top, 80, 0.01))
    }

    @Test func backgroundImageCoversTheScreenAndCropsTheMiddle() {
        func crop(_ w: Int, _ h: Int) -> [Int] { fit(w, h).backgroundCrop(imageWidth: 2560, imageHeight: 1440) }
        #expect(crop(2280, 1080) == [0, 114, 2560, 1326])
        #expect(crop(2400, 1080) == [0, 144, 2560, 1296])
        #expect(crop(2560, 1600) == [128, 0, 2432, 1440])
        #expect(crop(1920, 1080) == [0, 0, 2560, 1440])
    }

    @Test func convertsBothWays() {
        let layout = fit(2400, 1080)
        #expect(close(layout.screenX(0.5), 240 + 960, 0.01))
        #expect(close(layout.playX(1200), 0.5, 1e-6))
        #expect(close(layout.playY(270), 0.25, 1e-6))
        #expect(close(layout.size(0.06), 64.8, 0.01))
    }
}

@Suite struct ResumeRuleTests {
    private func resume(_ pause: Double, _ period: Int64, _ tPre: TPre, _ active: [Int64], _ start: Double) -> Double {
        ResumeRule.resumeFromMs(
            pauseMs: pause, passMs: Double(period), tPre: tPre, activeStartsMs: active, sessionStartMs: start)
    }

    @Test func rewindsOnePassWhenThatIsAtLeastTwoSeconds() {
        #expect(resume(10_000, 2_500, .onePass, [], 0) == 7_500)
    }

    @Test func rewindsAtLeastTwoSecondsForShortPasses() {
        #expect(resume(10_000, 1_300, .onePass, [], 0) == 8_000)
    }

    @Test func followsTheTPreSetting() {
        #expect(resume(10_000, 2_000, .twoPasses, [], 0) == 6_000)
        #expect(resume(10_000, 2_000, .oneAndHalfPasses, [], 0) == 7_000)
    }

    @Test func aHoldBeingPressedRewindsToBeforeItsStart() {
        #expect(resume(10_000, 2_000, .onePass, [4_000], 0) == 2_000)
    }

    @Test func theEarliestActiveNoteWins() {
        #expect(resume(10_000, 2_000, .onePass, [6_000, 3_000], 0) == 1_000)
    }

    @Test func aNoteStartedJustBeforeThePauseRewindsToTwoSecondsBeforeIt() {
        #expect(resume(10_000, 2_000, .onePass, [9_900], 0) == 7_900)
    }

    @Test func neverGoesBeforeTheSessionStart() {
        #expect(resume(500, 2_000, .onePass, [], -1_000) == -1_000)
        #expect(resume(5_000, 2_000, .onePass, [0], -1_000) == -1_000)
    }

    @Test func countdownShowsTheLastThreeBeatsBeforeThePausePoint() {
        func count(_ now: Double) -> Int { ResumeRule.countdownAt(nowMs: now, resumeEndMs: 10_000, beatMs: 500) }
        #expect(count(8_400) == 0)
        #expect(count(8_500) == 3)
        #expect(count(8_999) == 3)
        #expect(count(9_000) == 2)
        #expect(count(9_999) == 1)
        #expect(count(10_000) == 0)
    }
}
