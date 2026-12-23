extension Double {
    func toInt() -> Int {
        if isNaN { return 0 }
        if self >= Double(Int32.max) { return Int(Int32.max) }
        if self <= Double(Int32.min) { return Int(Int32.min) }
        return Int(self)
    }
}

extension Sequence {
    func stableSorted(precedes: (Element, Element) -> Bool) -> [Element] {
        enumerated()
            .sorted { a, b in
                if precedes(a.element, b.element) { return true }
                if precedes(b.element, a.element) { return false }
                return a.offset < b.offset
            }
            .map(\.element)
    }

    func groupedInOrder<K: Hashable>(by key: (Element) -> K) -> [[Element]] {
        var order: [K: Int] = [:]
        var groups: [[Element]] = []
        for element in self {
            let k = key(element)
            if let index = order[k] {
                groups[index].append(element)
            } else {
                order[k] = groups.count
                groups.append([element])
            }
        }
        return groups
    }
}
