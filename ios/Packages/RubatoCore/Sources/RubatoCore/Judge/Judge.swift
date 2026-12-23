public struct JudgeResult: Equatable, Sendable {
    public var judgments: [Judgment]
    public var unitCount: Int

    public init(judgments: [Judgment], unitCount: Int) {
        self.judgments = judgments
        self.unitCount = unitCount
    }

    public func gradeOf(noteIndex: Int, pointIndex: Int = 0) -> Grade? {
        judgments.last { $0.noteIndex == noteIndex && $0.pointIndex == pointIndex }?.grade
    }

    public func count(_ grade: Grade) -> Int { judgments.count { $0.grade == grade } }
}

public enum Judge {
    public static func judge(
        _ notes: [Note], sweep: Sweep, events: [TouchEvent], config: JudgeConfig = JudgeConfig()
    ) -> JudgeResult {
        let session = JudgeSession(notes, sweep: sweep, config: config)
        for event in events { session.onTouch(event) }
        session.finish()
        return JudgeResult(judgments: session.judgments, unitCount: session.unitCount)
    }
}
