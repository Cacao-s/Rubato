import Foundation

public struct DifficultyParams: Equatable, Sendable {
    public var tapLoad: Double
    public var holdHeadLoad: Double
    public var holdLoadPerSecond: Double
    public var holdMaxSeconds: Double
    public var lineHeadLoad: Double
    public var linePointLoad: Double
    public var simultaneousWindowMs: Int64
    public var simultaneousBonus: Double
    public var holdingFactor: Double
    public var segmentMs: Int64
    public var windowMs: Int64
    public var peakDecay: Double
    public var peakWeight: Double
    public var c: Double
    public var p: Double

    public init(
        tapLoad: Double = 1.0, holdHeadLoad: Double = 1.0, holdLoadPerSecond: Double = 0.4,
        holdMaxSeconds: Double = 2.0, lineHeadLoad: Double = 1.0, linePointLoad: Double = 0.5,
        simultaneousWindowMs: Int64 = 30, simultaneousBonus: Double = 0.25, holdingFactor: Double = 1.2,
        segmentMs: Int64 = 500, windowMs: Int64 = 2_000, peakDecay: Double = 0.9, peakWeight: Double = 0.75,
        c: Double = 1.0, p: Double = 2.0
    ) {
        self.tapLoad = tapLoad
        self.holdHeadLoad = holdHeadLoad
        self.holdLoadPerSecond = holdLoadPerSecond
        self.holdMaxSeconds = holdMaxSeconds
        self.lineHeadLoad = lineHeadLoad
        self.linePointLoad = linePointLoad
        self.simultaneousWindowMs = simultaneousWindowMs
        self.simultaneousBonus = simultaneousBonus
        self.holdingFactor = holdingFactor
        self.segmentMs = segmentMs
        self.windowMs = windowMs
        self.peakDecay = peakDecay
        self.peakWeight = peakWeight
        self.c = c
        self.p = p
    }
}

public enum Difficulty {
    public static let formulaVersion = 1

    public static let min = 1
    public static let max = 100

    public static func of(
        _ notes: [Note], rangeStartMs: Int64, rangeEndMs: Int64, params: DifficultyParams = DifficultyParams()
    ) -> Int {
        let effective = effectiveDensity(notes, rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs, params: params)
        let raw = params.c * pow(effective, params.p)
        return Swift.min(Swift.max(Swift.min(raw, 1e9).roundToInt(), min), max)
    }

    public static func effectiveDensity(
        _ notes: [Note], rangeStartMs: Int64, rangeEndMs: Int64, params: DifficultyParams = DifficultyParams()
    ) -> Double {
        precondition(rangeEndMs > rangeStartMs, "range end must be after start")
        if notes.isEmpty { return 0.0 }
        let sorted = notes.stableSorted { $0.t }
        let times = sorted.map(\.t)
        let loads = loads(sorted, times, params)

        var prefix = [Double](repeating: 0, count: loads.count + 1)
        for i in loads.indices { prefix[i + 1] = prefix[i] + loads[i] }
        let windowSeconds = Double(params.windowMs) / 1000.0
        let segments = Int((Double(rangeEndMs - rangeStartMs) / Double(params.segmentMs)).rounded(.up))
        var densities = (0..<segments).map { i -> Double in
            let end = rangeStartMs + Int64(i + 1) * params.segmentMs
            let from = upperBound(times, end - params.windowMs)
            let to = upperBound(times, end)
            return (prefix[to] - prefix[from]) / windowSeconds
        }
        densities.sort(by: >)
        var weighted = 0.0
        var weightSum = 0.0
        var weight = 1.0
        for density in densities {
            weighted += density * weight
            weightSum += weight
            weight *= params.peakDecay
        }
        let peak = weighted / weightSum
        let average = prefix[loads.count] / (Double(rangeEndMs - rangeStartMs) / 1000.0)
        return params.peakWeight * peak + (1 - params.peakWeight) * average
    }

    private static func loads(_ sorted: [Note], _ times: [Int64], _ params: DifficultyParams) -> [Double] {
        let holds = sorted.filter { $0.kind == .hold }
        var holdIndex = 0
        var latestHoldEnd = Int64.min
        return sorted.map { note in
            let base: Double =
                switch note {
                case .tap: params.tapLoad
                case .hold(let hold):
                    params.holdHeadLoad
                        + params.holdLoadPerSecond * Swift.min(Double(hold.durationMs) / 1000.0, params.holdMaxSeconds)
                case .line(let line): params.lineHeadLoad + params.linePointLoad * Double(line.points.count)
                }
            let together =
                upperBound(times, note.t + params.simultaneousWindowMs)
                - lowerBound(times, note.t - params.simultaneousWindowMs)
            let simultaneous = 1 + params.simultaneousBonus * Double(together - 1)
            while holdIndex < holds.count && holds[holdIndex].t < note.t {
                latestHoldEnd = Swift.max(latestHoldEnd, holds[holdIndex].endMs)
                holdIndex += 1
            }
            let holding = latestHoldEnd >= note.t ? params.holdingFactor : 1.0
            return base * simultaneous * holding
        }
    }

    private static func upperBound(_ sorted: [Int64], _ value: Int64) -> Int {
        var low = 0
        var high = sorted.count
        while low < high {
            let mid = (low + high) / 2
            if sorted[mid] <= value { low = mid + 1 } else { high = mid }
        }
        return low
    }

    private static func lowerBound(_ sorted: [Int64], _ value: Int64) -> Int {
        var low = 0
        var high = sorted.count
        while low < high {
            let mid = (low + high) / 2
            if sorted[mid] < value { low = mid + 1 } else { high = mid }
        }
        return low
    }
}
