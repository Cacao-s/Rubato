import Foundation

/// How loud a stretch of a song is over time, small enough to travel with a level.
/// Comparing it with another file tells whether that file is the same song, and how far its beginning is off.
public struct SongPrint: Equatable, Sendable {
    public static let hopMs: Int64 = 10
    public static let maxMs: Int64 = 60_000
    /// How far the beginning of two files of one song may be apart.
    public static let reachMs: Int64 = 15_000
    public static let maxTextLength = 20_000

    static let minHops = 500
    private static let hopSamples = 2_205
    private static let hopsPerHopSamples = 10
    private static let prefix = "v1"
    private static let meanReach = 50

    /// Song time of the first level.
    public let startMs: Int64
    public let levels: [UInt8]

    public init(startMs: Int64, levels: [UInt8]) {
        self.startMs = startMs
        self.levels = levels
    }

    public var endMs: Int64 { startMs + Int64(levels.count) * Self.hopMs }

    /// The part of a range a print is made of: its middle minute.
    public static func span(startMs: Int64, endMs: Int64) -> TimeSpan {
        let length = min(endMs - startMs, maxMs)
        let start = startMs + (endMs - startMs - length) / 2
        return TimeSpan(start, start + length)
    }

    /// `mono` is at `AnalysisAudio.sampleRate`. Nil when it is too short, or as good as silent.
    public static func of(_ mono: [Float], startMs: Int64) -> SongPrint? {
        let hops = mono.count * hopsPerHopSamples / hopSamples
        guard hops >= minHops else { return nil }
        var levels = [UInt8](repeating: 0, count: hops)
        mono.withUnsafeBufferPointer { samples in
            var previous = samples[0]
            for hop in 0..<hops {
                let from = hop * hopSamples / hopsPerHopSamples
                let to = (hop + 1) * hopSamples / hopsPerHopSamples
                var energy = 0.0
                for i in from..<to {
                    let step = Double(samples[i] - previous)
                    previous = samples[i]
                    energy += step * step
                }
                let decibels = 10 * log10(energy / Double(to - from) + 1e-9)
                levels[hop] = UInt8(min(max((decibels + 90) * 2.5, 0), 255).rounded())
            }
        }
        guard levels.contains(where: { $0 != levels[0] }) else { return nil }
        return SongPrint(startMs: startMs, levels: levels)
    }

    public func shifted(byMs offset: Int64) -> SongPrint { SongPrint(startMs: startMs + offset, levels: levels) }

    // MARK: Text

    public var text: String { "\(Self.prefix);\(startMs);\(Data(levels).base64EncodedString())" }

    /// Nil when it was not written by a version this one understands.
    public init?(text: String) {
        guard text.utf8.count <= Self.maxTextLength else { return nil }
        let parts = text.split(separator: ";", omittingEmptySubsequences: false)
        guard parts.count == 3, parts[0] == Self.prefix, let start = Int64(parts[1]), abs(start) <= 1_000_000_000,
            let data = Data(base64Encoded: String(parts[2])), data.count >= Self.minHops
        else { return nil }
        self.init(startMs: start, levels: [UInt8](data))
    }

    // MARK: Comparing

    public struct Match: Equatable, Sendable {
        /// 1 for the same recording, around 0 for unrelated songs.
        public let likeness: Double
        /// How much later the same moment comes in the other file.
        public let offsetMs: Int64

        public init(likeness: Double, offsetMs: Int64) {
            self.likeness = likeness
            self.offsetMs = offsetMs
        }
    }

    /// The stretch of the other file to make a print of before calling `match`.
    public func searchSpan(durationMs: Int64) -> TimeSpan? {
        let start = max(startMs - Self.reachMs, 0)
        let end = min(endMs + Self.reachMs, durationMs)
        return end - start >= Int64(Self.minHops) * Self.hopMs ? TimeSpan(start, end) : nil
    }

    /// Finds this print in `other`. Nil when they never overlap enough.
    public func match(_ other: SongPrint) -> Match? {
        let mine = Self.detrended(levels)
        let theirs = Self.detrended(other.levels)
        let base = other.startMs - startMs
        let first = Int((Double(-Self.reachMs - base) / Double(Self.hopMs)).rounded(.up))
        let last = Int((Double(Self.reachMs - base) / Double(Self.hopMs)).rounded(.down))
        let needed = max(Self.minHops, mine.count / 2)
        guard first <= last else { return nil }

        let mySums = Sums(mine)
        let theirSums = Sums(theirs)
        var likeness = [Double](repeating: -1, count: last - first + 1)
        var rank = likeness
        mine.withUnsafeBufferPointer { a in
            theirs.withUnsafeBufferPointer { b in
                for lag in first...last {
                    let low = max(0, -lag)
                    let high = min(a.count, b.count - lag)
                    guard high - low >= needed else { continue }
                    var dot: Float = 0
                    var i = low
                    while i < high {
                        dot += a[i] * b[i + lag]
                        i += 1
                    }
                    let n = Double(high - low)
                    let (sumA, squareA) = mySums.over(low, high)
                    let (sumB, squareB) = theirSums.over(low + lag, high + lag)
                    let spread = (squareA - sumA * sumA / n) * (squareB - sumB * sumB / n)
                    let value = spread > 1e-6 ? (Double(dot) - sumA * sumB / n) / spread.squareRoot() : 0
                    likeness[lag - first] = value
                    rank[lag - first] = value * (0.5 + 0.5 * n / Double(a.count))
                }
            }
        }
        guard let best = rank.indices.max(by: { rank[$0] < rank[$1] }), likeness[best] > -1 else { return nil }
        var peak = Double(best + first)
        if best > 0, best < likeness.count - 1, likeness[best - 1] > -1, likeness[best + 1] > -1 {
            let bend = likeness[best - 1] - 2 * likeness[best] + likeness[best + 1]
            if bend < 0 { peak += min(max(0.5 * (likeness[best - 1] - likeness[best + 1]) / bend, -0.5), 0.5) }
        }
        return Match(likeness: likeness[best], offsetMs: base + Int64((peak * Double(Self.hopMs)).rounded()))
    }

    /// Decibels above the mean of the second around them, so a quieter or equalised copy still matches.
    private static func detrended(_ levels: [UInt8]) -> [Float] {
        var sums = [0]
        sums.reserveCapacity(levels.count + 1)
        for level in levels { sums.append(sums[sums.count - 1] + Int(level)) }
        return levels.indices.map { i in
            let low = max(0, i - meanReach)
            let high = min(levels.count, i + meanReach + 1)
            return Float(Double(levels[i]) - Double(sums[high] - sums[low]) / Double(high - low)) * 0.4
        }
    }

    private struct Sums {
        private var plain = [0.0]
        private var squared = [0.0]

        init(_ values: [Float]) {
            plain.reserveCapacity(values.count + 1)
            squared.reserveCapacity(values.count + 1)
            for value in values {
                plain.append(plain[plain.count - 1] + Double(value))
                squared.append(squared[squared.count - 1] + Double(value) * Double(value))
            }
        }

        func over(_ low: Int, _ high: Int) -> (sum: Double, squares: Double) {
            (plain[high] - plain[low], squared[high] - squared[low])
        }
    }
}
