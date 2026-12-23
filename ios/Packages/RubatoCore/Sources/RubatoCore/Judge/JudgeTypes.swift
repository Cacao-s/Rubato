public enum Grade: String, CaseIterable, Sendable {
    case perfect
    case great
    case good
    case miss

    public var code: String { rawValue }

    public var scorePercent: Int {
        switch self {
        case .perfect: 100
        case .great: 70
        case .good: 30
        case .miss: 0
        }
    }
}

public struct JudgeConfig: Equatable, Sendable {
    public static let perfectWindowMs = 50.0
    public static let greatWindowMs = 100.0
    public static let goodWindowMs = 150.0

    public let perfectMs: Double
    public let greatMs: Double
    public let goodMs: Double
    public let hitRadius: Double
    public let lineFollowRadius: Double
    public let holdReleaseToleranceMs: Double
    public let lineChainWindowMs: Double

    public init(
        perfectMs: Double = JudgeConfig.perfectWindowMs, greatMs: Double = JudgeConfig.greatWindowMs,
        goodMs: Double = JudgeConfig.goodWindowMs, hitRadius: Double = Geometry.hitRadius,
        lineFollowRadius: Double = Geometry.noteRadius * 2, holdReleaseToleranceMs: Double = 0.0,
        lineChainWindowMs: Double = 500.0
    ) {
        precondition(
            perfectMs >= 0 && perfectMs <= greatMs && greatMs <= goodMs,
            "windows must satisfy 0 <= perfect <= great <= good")
        precondition(hitRadius > 0 && lineFollowRadius > 0, "radii must be > 0")
        precondition(holdReleaseToleranceMs >= 0 && lineChainWindowMs >= 0, "tolerances must be >= 0")
        self.perfectMs = perfectMs
        self.greatMs = greatMs
        self.goodMs = goodMs
        self.hitRadius = hitRadius
        self.lineFollowRadius = lineFollowRadius
        self.holdReleaseToleranceMs = holdReleaseToleranceMs
        self.lineChainWindowMs = lineChainWindowMs
    }

    public func gradeFor(_ offsetMs: Double) -> Grade? {
        let distance = abs(offsetMs)
        if distance <= perfectMs { return .perfect }
        if distance <= greatMs { return .great }
        if distance <= goodMs { return .good }
        return nil
    }
}

public enum TouchAction: CaseIterable, Sendable {
    case down
    case move
    case up
    case cancel
}

public struct TouchEvent: Equatable, Sendable {
    public var timeMs: Double
    public var pointerId: Int
    public var action: TouchAction
    public var x: Double
    public var y: Double

    public init(timeMs: Double, pointerId: Int, action: TouchAction, x: Double, y: Double) {
        self.timeMs = timeMs
        self.pointerId = pointerId
        self.action = action
        self.x = x
        self.y = y
    }
}

public struct Judgment: Equatable, Sendable {
    public var noteIndex: Int
    public var pointIndex: Int
    public var grade: Grade
    public var timeMs: Double
    public var offsetMs: Double?

    public init(noteIndex: Int, pointIndex: Int, grade: Grade, timeMs: Double, offsetMs: Double?) {
        self.noteIndex = noteIndex
        self.pointIndex = pointIndex
        self.grade = grade
        self.timeMs = timeMs
        self.offsetMs = offsetMs
    }
}

public enum JudgeEvent: Equatable, Sendable {
    case judged(Judgment)
    case holdPressed(noteIndex: Int, grade: Grade, offsetMs: Double, timeMs: Double)
    case voided(noteIndex: Int, judgments: [Judgment])
}

public enum NoteState: CaseIterable, Sendable {
    case pending
    case active
    case done
}
