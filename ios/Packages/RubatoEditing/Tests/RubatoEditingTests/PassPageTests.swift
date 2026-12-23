import RubatoCore
import Testing

@testable import RubatoEditing

@Suite struct PassPageTests {
    private let sweep = Sweep(periodMs: 1_500, originMs: 100, yTop: Geometry.yTop, yBot: Geometry.yBot, firstDir: .down)

    private func visible(_ start: Int64, _ end: Int64) -> ClosedRange<Int64> {
        PassPage.visibleRange(sweep, rangeStartMs: start, rangeEndMs: end)
    }

    private func label(_ index: Int64, _ start: Int64, _ end: Int64) -> [Int64] {
        let span = PassPage(sweep, index).labelSpan(rangeStartMs: start, rangeEndMs: end)
        return [span.0, span.1]
    }

    @Test func aPassThatOnlyTouchesTheRangeStartIsSkipped() {
        #expect(visible(0, 10_000).lowerBound == 0)
    }

    @Test func aPassWithTooLittleOverlapAtTheStartIsSkipped() {
        #expect(visible(1_450, 10_000).lowerBound == 1)
        #expect(visible(1_300, 10_000).lowerBound == 0)
    }

    @Test func aPassThatOnlyTouchesTheRangeEndIsSkipped() {
        #expect(visible(0, 3_110).upperBound == 1)
        #expect(visible(0, 3_400).upperBound == 2)
    }

    @Test func aRangeShorterThanOnePassKeepsOnePass() {
        #expect(visible(200, 260) == 0...0)
    }

    @Test func theFirstPassLabelStartsAtTheRangeStart() {
        #expect(label(visible(1_300, 10_000).lowerBound, 1_300, 10_000) == [1_300, 1_600])
    }

    @Test func theLastPassLabelEndsAtTheRangeEnd() {
        #expect(label(visible(0, 3_400).upperBound, 0, 3_400) == [3_100, 3_400])
    }

    @Test func aPassInsideTheRangeKeepsItsOwnTimes() {
        #expect(label(1, 0, 10_000) == [1_600, 3_100])
    }

    @Test func aRangeShorterThanOnePassLabelsJustTheRange() {
        #expect(label(0, 200, 260) == [200, 260])
    }
}
