public enum Scoring {
    public static func score(perfect: Int, great: Int, good: Int, totalUnits: Int) -> Int64 {
        precondition(totalUnits > 0, "totalUnits must be > 0")
        precondition(perfect >= 0 && great >= 0 && good >= 0, "counts must be >= 0")
        precondition(perfect + great + good <= totalUnits, "more judged units than totalUnits")
        let earned =
            Int64(Grade.perfect.scorePercent) * Int64(perfect)
            + Int64(Grade.great.scorePercent) * Int64(great)
            + Int64(Grade.good.scorePercent) * Int64(good)
        return maxScore * earned / (100 * Int64(totalUnits))
    }
}

public struct ScoreSummary: Equatable, Sendable {
    public var score: Int64
    public var rank: Rank
    public var maxCombo: Int
    public var perfect: Int
    public var great: Int
    public var good: Int
    public var miss: Int

    public init(score: Int64, rank: Rank, maxCombo: Int, perfect: Int, great: Int, good: Int, miss: Int) {
        self.score = score
        self.rank = rank
        self.maxCombo = maxCombo
        self.perfect = perfect
        self.great = great
        self.good = good
        self.miss = miss
    }
}

public final class ScoreTracker {
    public let totalUnits: Int
    public private(set) var perfect = 0
    public private(set) var great = 0
    public private(set) var good = 0
    public private(set) var miss = 0
    public private(set) var combo = 0
    public private(set) var maxCombo = 0

    public init(_ totalUnits: Int) {
        precondition(totalUnits > 0, "totalUnits must be > 0")
        self.totalUnits = totalUnits
    }

    public var judgedUnits: Int { perfect + great + good + miss }

    public var score: Int64 { Scoring.score(perfect: perfect, great: great, good: good, totalUnits: totalUnits) }

    public var rank: Rank { Rank.of(score) }

    public func add(_ grade: Grade) {
        precondition(judgedUnits < totalUnits, "more judgments than units")
        switch grade {
        case .perfect: perfect += 1
        case .great: great += 1
        case .good: good += 1
        case .miss: miss += 1
        }
        combo = grade == .miss ? 0 : combo + 1
        maxCombo = max(maxCombo, combo)
    }

    public func summary() -> ScoreSummary {
        ScoreSummary(
            score: score, rank: rank, maxCombo: maxCombo, perfect: perfect, great: great, good: good, miss: miss)
    }

    public static func of<S: Sequence>(_ grades: S, totalUnits: Int) -> ScoreTracker where S.Element == Grade {
        let tracker = ScoreTracker(totalUnits)
        for grade in grades { tracker.add(grade) }
        return tracker
    }
}
