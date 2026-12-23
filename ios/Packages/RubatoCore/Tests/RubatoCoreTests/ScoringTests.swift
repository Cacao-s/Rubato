import Testing

@testable import RubatoCore

@Suite struct ScoringTests {
    private func score(_ p: Int, _ gr: Int, _ go: Int, _ n: Int) -> Int64 {
        Scoring.score(perfect: p, great: gr, good: go, totalUnits: n)
    }

    @Test func matchesDataModelExample() {
        let value = Scoring.score(perfect: 250, great: 30, good: 5, totalUnits: 292)
        #expect(value == 933_219)
        #expect(Rank.of(value) == .aPlus)
    }

    @Test func gradesAreWorth100And70And30AndZeroPercent() {
        #expect(Grade.allCases.map(\.scorePercent) == [100, 70, 30, 0])
        #expect(Grade.allCases.map(\.code) == ["perfect", "great", "good", "miss"])
        #expect(score(4, 0, 0, 4) == 1_000_000)
        #expect(score(0, 4, 0, 4) == 700_000)
        #expect(score(0, 0, 4, 4) == 300_000)
        #expect(score(0, 0, 0, 4) == 0)
        #expect(score(2, 1, 0, 3) == 900_000)
    }

    @Test func roundsDownSoOnlyAllPerfectIsMax() {
        #expect(score(2, 0, 1, 3) == 766_666)
        #expect(score(19_999, 1, 0, 20_000) == 999_985)
        #expect(score(19_999, 0, 0, 20_000) == 999_950)
        #expect(score(20_000, 0, 0, 20_000) == maxScore)
    }

    @Test func usesLongArithmeticForHugeCharts() {
        #expect(score(1_000_000, 0, 0, 1_000_000) == maxScore)
        #expect(score(999_999, 1, 0, 1_000_000) == 999_999)
    }

    @Test func scoreDuringPlayUsesJudgedCountsOverTheWholeN() {
        #expect(score(1, 0, 0, 4) == 250_000)
    }

    @Test func rejectsImpossibleCounts() async {
        await #expect(processExitsWith: .failure) { _ = Scoring.score(perfect: 0, great: 0, good: 0, totalUnits: 0) }
        await #expect(processExitsWith: .failure) { _ = Scoring.score(perfect: 3, great: 1, good: 1, totalUnits: 4) }
        await #expect(processExitsWith: .failure) { _ = Scoring.score(perfect: -1, great: 0, good: 0, totalUnits: 4) }
    }

    @Test func comboCountsConsecutiveNonMissesAndResetsOnMiss() {
        let tracker = ScoreTracker(8)
        let grades: [Grade] = [.perfect, .perfect, .great, .miss, .perfect, .good, .miss, .miss]
        let combos = grades.map { grade -> Int in
            tracker.add(grade)
            return tracker.combo
        }
        #expect(combos == [1, 2, 3, 0, 1, 2, 0, 0])
        #expect(tracker.maxCombo == 3)
        #expect(
            tracker.summary()
                == ScoreSummary(score: score(3, 1, 1, 8), rank: .c, maxCombo: 3, perfect: 3, great: 1, good: 1, miss: 3))
    }

    @Test func rebuildingFromGradesMatchesAddingOneByOne() {
        let grades: [Grade] = [.perfect, .miss, .great, .great, .perfect]
        let incremental = ScoreTracker(5)
        for grade in grades { incremental.add(grade) }
        #expect(incremental.summary() == ScoreTracker.of(grades, totalUnits: 5).summary())
        #expect(incremental.combo == ScoreTracker.of(grades, totalUnits: 5).combo)
    }

    @Test func rankFollowsTheThresholds() {
        func rankOf(_ perfect: Int, _ great: Int, _ total: Int) -> Rank {
            let grades =
                Array(repeating: Grade.perfect, count: perfect) + Array(repeating: .great, count: great)
                + Array(repeating: .miss, count: total - perfect - great)
            return ScoreTracker.of(grades, totalUnits: total).rank
        }
        #expect(rankOf(98, 0, 100) == .sPlus)
        #expect(rankOf(97, 1, 100) == .s)
        #expect(rankOf(7, 0, 10) == .cPlus)
        #expect(rankOf(6, 1, 10) == .c)
    }

    @Test func trackerRefusesMoreJudgmentsThanUnits() async {
        await #expect(processExitsWith: .failure) {
            let tracker = ScoreTracker(1)
            tracker.add(.perfect)
            tracker.add(.perfect)
        }
        await #expect(processExitsWith: .failure) { _ = ScoreTracker(0) }
    }
}
