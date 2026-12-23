import Foundation

extension Double {
    public func roundToLong() -> Int64 {
        if isNaN { return 0 }
        let r = roundedHalfUp
        if r >= Double(Int64.max) { return .max }
        if r <= Double(Int64.min) { return .min }
        return Int64(r)
    }

    public func roundToInt() -> Int {
        if isNaN { return 0 }
        return Int(Swift.min(Swift.max(roundedHalfUp, Double(Int32.min)), Double(Int32.max)))
    }

    private var roundedHalfUp: Double {
        let low = rounded(.down)
        return self - low >= 0.5 ? low + 1 : low
    }
}

extension Float {
    public func roundToInt() -> Int { Double(self).roundToInt() }
}

public func floorMod(_ a: Int64, _ b: Int64) -> Int64 {
    let r = a % b
    return r != 0 && (r < 0) != (b < 0) ? r + b : r
}

extension Sequence {
    public func stableSorted<K: Comparable>(by key: (Element) -> K) -> [Element] {
        enumerated().map { (key($0.element), $0.offset, $0.element) }
            .sorted { $0.0 != $1.0 ? $0.0 < $1.0 : $0.1 < $1.1 }
            .map(\.2)
    }
}
