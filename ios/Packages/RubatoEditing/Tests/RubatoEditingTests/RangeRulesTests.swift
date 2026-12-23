import RubatoCore
import RubatoGenerator
import Testing

@testable import RubatoEditing

@Suite struct RangeRulesTests {
    private let notes = [
        EditFixtures.auto(5_000, 0.3), EditFixtures.auto(15_000, 0.6), EditFixtures.auto(25_000, 0.3),
        EditFixtures.auto(35_000, 0.6), EditFixtures.auto(55_000, 0.3),
    ]

    private var chart: Chart {
        var chart = EditFixtures.chart(notes)
        chart.analyzed = [AnalyzedSpan(startMs: 0, endMs: 40_000, gen: "1.0.0", cfg: 1)]
        return chart
    }

    private func plan(_ start: Int64, _ end: Int64, music: Bool = true) -> RangePlan {
        RangeRules.plan(chart, oldStartMs: 0, oldEndMs: 30_000, newStartMs: start, newEndMs: end, hasMusic: music)
    }

    private func isImmediate(_ plan: RangePlan) -> Bool {
        if case .immediate = plan { return true }
        return false
    }

    @Test func lengthLimitsAre10SecondsTo5Minutes() {
        #expect(RangeRules.validate(0, 9_999) == .tooShort)
        #expect(RangeRules.validate(0, 10_000) == nil)
        #expect(RangeRules.validate(0, 300_000) == nil)
        #expect(RangeRules.validate(0, 300_001) == .tooLong)
        #expect(RangeRules.validate(-1, 20_000) == .beforeStart)
        #expect(RangeRules.validate(0, 20_000, songDurationMs: 15_000) == .beyondSong)
        #expect(RangeRules.validate(1, Int64.min) == .tooShort)
        #expect(plan(0, 400_000) == .invalid(.tooLong))
    }

    @Test func shrinkingHidesThePointsOutsideWithoutDeleting() {
        #expect(plan(0, 20_000) == .immediate(hidden: 1, returning: 0))
        let state = ChartEditing.withRange(EditFixtures.state(notes), startMs: 0, endMs: 20_000)
        #expect(state.playable.count == 2)
        #expect(state.chart.notes.count == 5)
    }

    @Test func wideningInsideAnalysedSpansBringsHiddenPointsBack() {
        #expect(plan(0, 40_000) == .immediate(hidden: 0, returning: 1))
        let state = ChartEditing.withRange(EditFixtures.state(notes, end: 20_000), startMs: 0, endMs: 40_000)
        #expect(state.playable.count == 4)
    }

    @Test func wideningToANeverAnalysedPlaceNeedsAnalysisWhenMusicIsThere() {
        guard case .needAnalysis(let missing, _, _) = plan(0, 50_000) else {
            Issue.record("expected needAnalysis")
            return
        }
        #expect(missing == [TimeSpan(40_000, 50_000)])
    }

    @Test func withoutMusicOnlyShrinkOrWidenWithinTheAnalysedRange() {
        #expect(isImmediate(plan(0, 35_000, music: false)))
        #expect(isImmediate(plan(5_000, 20_000, music: false)))
        guard case .noMusic(_, let reachable) = plan(0, 50_000, music: false) else {
            Issue.record("expected noMusic")
            return
        }
        #expect(reachable == TimeSpan(0, 40_000))
    }

    @Test func sameRangeIsUnchanged() {
        #expect(plan(0, 30_000) == .unchanged)
    }

    @Test func adjacentAnalysedSpansMergeForTheReachableRange() {
        var c = chart
        c.analyzed = [
            AnalyzedSpan(startMs: 0, endMs: 20_000, gen: "1.0.0", cfg: 1),
            AnalyzedSpan(startMs: 20_000, endMs: 50_000, gen: "1.0.0", cfg: 1),
            AnalyzedSpan(startMs: 70_000, endMs: 80_000, gen: "1.0.0", cfg: 1),
        ]
        #expect(RangeRules.reachableSpan(c, aroundMs: 10_000) == TimeSpan(0, 50_000))
        #expect(RangeRules.reachableSpan(c, aroundMs: 75_000) == TimeSpan(70_000, 80_000))
        #expect(RangeRules.reachableSpan(c, aroundMs: 60_000) == nil)
    }
}
