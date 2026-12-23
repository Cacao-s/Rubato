public struct NoteCounts: Equatable, Sendable {
    public var tap: Int
    public var hold: Int
    public var line: Int

    public init(tap: Int, hold: Int, line: Int) {
        self.tap = tap
        self.hold = hold
        self.line = line
    }
}

public enum ChartStats {
    public static let simultaneousWindowMs: Int64 = 30
    public static let maxSimultaneousAuto = 2
    public static let maxSimultaneousManual = 10

    public static func counts(_ notes: [Note]) -> NoteCounts {
        NoteCounts(
            tap: notes.count { $0.kind == .tap },
            hold: notes.count { $0.kind == .hold },
            line: notes.count { $0.kind == .line })
    }

    public static func maxSimultaneous(_ notes: [Note]) -> Int {
        if notes.isEmpty { return 0 }
        let presses = notes.stableSorted { $0.t }
        let longOnes = presses.filter { $0.kind != .tap }
        var activeEnds: [Int64] = []
        var longIndex = 0
        var best = 0
        var i = 0
        while i < presses.count {
            let groupStart = presses[i].t
            var j = i
            while j < presses.count && presses[j].t - groupStart <= simultaneousWindowMs { j += 1 }
            while longIndex < longOnes.count && longOnes[longIndex].t < groupStart {
                activeEnds.append(longOnes[longIndex].endMs)
                longIndex += 1
            }
            activeEnds.removeAll { $0 < groupStart }
            best = max(best, (j - i) + activeEnds.count)
            i = j
        }
        return best
    }
}
