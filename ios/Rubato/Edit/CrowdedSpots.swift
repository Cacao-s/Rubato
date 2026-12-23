import RubatoCore

enum CrowdedSpots {
    static func times(_ notes: [Note], limit: Int?) -> [Int64] {
        guard let limit, notes.count > limit else { return [] }
        let presses = notes.sorted { $0.t < $1.t }
        var held: [Int64] = []
        var spots: [Int64] = []
        var index = 0
        while index < presses.count {
            let start = presses[index].t
            let group = presses[index...].prefix { $0.t - start <= ChartStats.simultaneousWindowMs }
            held.removeAll { $0 < start }
            if group.count + held.count > limit { spots.append(start) }
            held += group.filter { $0.kind != .tap }.map(\.endMs)
            index = group.endIndex
        }
        return spots
    }

    static func next(_ spots: [Int64], after timeMs: Int64) -> Int64? { spots.first { $0 > timeMs } ?? spots.first }
}
