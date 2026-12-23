import RubatoCore

public enum PrepareAlert: Equatable, Sendable {
    case missingMusic
    case uncalibrated(device: OutputDevice)
    case touchLimit(simultaneous: Int, fingers: Int?, guaranteed: Int)
}

public struct PrepareAnswers: Equatable, Sendable {
    public var missingMusicAccepted: Bool
    public var calibrationSkipped: Bool
    public var touchAccepted: Bool

    public init(missingMusicAccepted: Bool = false, calibrationSkipped: Bool = false, touchAccepted: Bool = false) {
        self.missingMusicAccepted = missingMusicAccepted
        self.calibrationSkipped = calibrationSkipped
        self.touchAccepted = touchAccepted
    }
}

public enum PrepareChecks {
    public static func alerts(
        hasMusic: Bool, output: OutputDevice?, calibrated: Bool, simultaneous: Int, touchMax: Int?,
        guaranteedFingers: Int, alreadyWarned: Bool, answers: PrepareAnswers
    ) -> [PrepareAlert] {
        var result: [PrepareAlert] = []
        if !hasMusic && !answers.missingMusicAccepted { result.append(.missingMusic) }
        if hasMusic, let output, !calibrated, !answers.calibrationSkipped { result.append(.uncalibrated(device: output)) }
        let limit = touchMax ?? guaranteedFingers
        if simultaneous > limit && !answers.touchAccepted && !(touchMax != nil && alreadyWarned) {
            result.append(.touchLimit(simultaneous: simultaneous, fingers: touchMax, guaranteed: guaranteedFingers))
        }
        return result
    }
}
