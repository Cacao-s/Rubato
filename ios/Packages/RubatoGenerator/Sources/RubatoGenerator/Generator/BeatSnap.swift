import Foundation
import RubatoCore

public enum BeatSnap {
    public static let divisions = [1, 2, 3, 4]
    public static let finestDivision = 4

    public static func snap(_ timeMs: Int64, beats: [Int64], division: Int = finestDivision) -> Int64 {
        precondition(division >= 1, "division must be >= 1: \(division)")
        if beats.count < 2 { return timeMs }
        return BeatIndex(beats).snap(timeMs, division: division)
    }
}

extension Timing {
    public func snap(_ timeMs: Int64, division: Int = BeatSnap.finestDivision) -> Int64 {
        BeatSnap.snap(timeMs, beats: beats, division: division)
    }
}

public struct BeatIndex: Sendable {
    private let beats: [Int64]

    public init(_ beats: [Int64]) {
        precondition(beats.count >= 2, "need at least 2 beats")
        self.beats = beats
    }

    public var size: Int { beats.count }

    public func beatMs(_ index: Int) -> Int64 { beats[index] }

    public func position(_ timeMs: Double) -> Double {
        let n = beats.count
        if timeMs <= Double(beats[0]) { return (timeMs - Double(beats[0])) / Double(beats[1] - beats[0]) }
        if timeMs >= Double(beats[n - 1]) {
            return Double(n - 1) + (timeMs - Double(beats[n - 1])) / Double(beats[n - 1] - beats[n - 2])
        }
        var low = 0
        var high = n - 1
        while high - low > 1 {
            let mid = (low + high) / 2
            if Double(beats[mid]) <= timeMs { low = mid } else { high = mid }
        }
        return Double(low) + (timeMs - Double(beats[low])) / Double(beats[low + 1] - beats[low])
    }

    public func timeAt(_ position: Double) -> Double {
        let n = beats.count
        let i = position.rounded(.down).toInt()
        if i < 0 { return Double(beats[0]) + position * Double(beats[1] - beats[0]) }
        if i >= n - 1 {
            return Double(beats[n - 1]) + (position - Double(n - 1)) * Double(beats[n - 1] - beats[n - 2])
        }
        return Double(beats[i]) + (position - Double(i)) * Double(beats[i + 1] - beats[i])
    }

    public func beatLengthAt(_ timeMs: Double) -> Double {
        let i = min(max(position(timeMs).rounded(.down).toInt(), 0), beats.count - 2)
        return Double(beats[i + 1] - beats[i])
    }

    public func snap(_ timeMs: Int64, division: Int) -> Int64 {
        let position = position(Double(timeMs))
        return timeAt(Double((position * Double(division)).roundToLong()) / Double(division)).roundToLong()
    }

    public func distanceToGrid(_ timeMs: Int64, division: Int) -> Double {
        Double(abs(snap(timeMs, division: division) - timeMs))
    }
}
