public let maxScore: Int64 = 1_000_000

public enum Rank: String, CaseIterable, Sendable {
    case sPlus = "s_plus"
    case s
    case aPlus = "a_plus"
    case a
    case bPlus = "b_plus"
    case b
    case cPlus = "c_plus"
    case c

    public var code: String { rawValue }

    public var minScore: Int64 {
        switch self {
        case .sPlus: 980_000
        case .s: 950_000
        case .aPlus: 920_000
        case .a: 880_000
        case .bPlus: 840_000
        case .b: 800_000
        case .cPlus: 700_000
        case .c: 0
        }
    }

    public static func of(_ score: Int64) -> Rank {
        precondition((0...maxScore).contains(score), "score out of range")
        return allCases.first { score >= $0.minScore }!
    }
}
