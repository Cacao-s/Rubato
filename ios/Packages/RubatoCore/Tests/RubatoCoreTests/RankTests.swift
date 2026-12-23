import Testing

@testable import RubatoCore

@Suite struct RankTests {
    @Test func thresholdsMatchF4() {
        let cases: [(Int64, Rank)] = [
            (1_000_000, .sPlus), (980_000, .sPlus), (979_999, .s), (950_000, .s), (949_999, .aPlus),
            (920_000, .aPlus), (919_999, .a), (880_000, .a), (879_999, .bPlus), (840_000, .bPlus), (839_999, .b),
            (800_000, .b), (799_999, .cPlus), (700_000, .cPlus), (699_999, .c), (0, .c),
        ]
        for (score, rank) in cases {
            #expect(Rank.of(score) == rank, "score \(score)")
        }
    }

    @Test func codesMatchDatabaseCheck() {
        #expect(Rank.allCases.map(\.code) == ["s_plus", "s", "a_plus", "a", "b_plus", "b", "c_plus", "c"])
    }

    @Test func rejectsScoreOutOfRange() async {
        await #expect(processExitsWith: .failure) { _ = Rank.of(-1) }
        await #expect(processExitsWith: .failure) { _ = Rank.of(maxScore + 1) }
    }
}
