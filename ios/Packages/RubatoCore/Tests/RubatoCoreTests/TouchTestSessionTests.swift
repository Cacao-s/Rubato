import Testing

@testable import RubatoCore

@Suite struct TouchTestSessionTests {
    @Test func recordsMaxFingersAndFinishesWhenAllLift() {
        let s = TouchTestSession()
        #expect(!s.finished)
        for n in [1, 2, 3, 4, 5, 4, 3] { s.onPointerCount(n) }
        #expect(s.max == 5)
        #expect(s.current == 3)
        #expect(!s.finished)
        for n in [2, 1, 0] { s.onPointerCount(n) }
        #expect(s.finished)
        #expect(s.max == 5)
    }

    @Test func retryClears() {
        let s = TouchTestSession()
        s.onPointerCount(3)
        s.onPointerCount(0)
        s.reset()
        #expect(s.max == 0)
        #expect(!s.finished)
    }

    @Test func countsAtMostTenAndDoesNotStoreZero() {
        let s = TouchTestSession()
        s.onPointerCount(12)
        #expect(s.max == 10)
        #expect(normalizedTouchMax(12) == 10)
        #expect(normalizedTouchMax(7) == 7)
        #expect(normalizedTouchMax(0) == nil)
    }
}
