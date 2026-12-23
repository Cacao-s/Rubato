public enum CalibrationParams {
    public static let bpm = 110
    public static let tapCount = 12
    public static let warmupTaps = 4
    public static let extraBeats = 4
    public static let outlierMs = 100.0
    public static let maxSpreadMs = 50.0
    public static let minKept = 5
    public static let offsetMinMs = -200
    public static let offsetMaxMs = 800
    public static let offsetStepMs = 5
    public static let beatIntervalUs: Int64 = 60_000_000 / Int64(bpm)
}

public enum CalibrationResult: Equatable, Sendable {
    case success(offsetMs: Int, spreadMs: Double)
    case tooScattered
    case notEnoughTaps
}

public func clampOffset(_ offsetMs: Int) -> Int {
    min(max(offsetMs, CalibrationParams.offsetMinMs), CalibrationParams.offsetMaxMs)
}

public func stepOffset(_ offsetMs: Int, steps: Int) -> Int {
    clampOffset(offsetMs + steps * CalibrationParams.offsetStepMs)
}

public func matchTapsToBeats(_ tapTimesMs: [Double], _ beatTimesMs: [Double]) -> [Double] {
    if beatTimesMs.isEmpty { return [] }
    let halfInterval = Double(CalibrationParams.beatIntervalUs) / 2000.0
    var bestByBeat: [Int: (tap: Int, diff: Double)] = [:]
    for (tapIndex, tap) in tapTimesMs.enumerated() {
        var beat = 0
        for i in beatTimesMs.indices where abs(tap - beatTimesMs[i]) < abs(tap - beatTimesMs[beat]) { beat = i }
        let diff = tap - beatTimesMs[beat]
        if abs(diff) > halfInterval { continue }
        if let current = bestByBeat[beat], abs(diff) >= abs(current.diff) { continue }
        bestByBeat[beat] = (tapIndex, diff)
    }
    return bestByBeat.values.sorted { $0.tap < $1.tap }.map(\.diff)
}

public func estimateOffset(_ tapOffsetsMs: [Double]) -> CalibrationResult {
    let counted = Array(tapOffsetsMs.dropFirst(CalibrationParams.warmupTaps))
    if counted.count < CalibrationParams.minKept { return .notEnoughTaps }
    let firstMedian = median(counted)
    let kept = counted.filter { abs($0 - firstMedian) <= CalibrationParams.outlierMs }
    if kept.count < CalibrationParams.minKept { return .tooScattered }
    let center = median(kept)
    let spread = 1.4826 * median(kept.map { abs($0 - center) })
    if spread > CalibrationParams.maxSpreadMs { return .tooScattered }
    return .success(offsetMs: clampOffset(center.roundToInt()), spreadMs: spread)
}

func median(_ values: [Double]) -> Double {
    let sorted = values.sorted()
    let n = sorted.count
    return n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2
}
