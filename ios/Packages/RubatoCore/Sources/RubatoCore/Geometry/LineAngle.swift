import Foundation

extension LineNote {
    public func firstFlatSegment(_ sweep: Sweep, minAngleDeg: Double = Geometry.lineMinAngleDeg) -> Int {
        let eps = 1e-9
        let minTan = tan(minAngleDeg / 180.0 * Double.pi)
        var px = x
        var py = sweep.yAt(t)
        for (index, point) in points.enumerated() {
            let y = sweep.yAt(point.t)
            let dy = abs(y - py)
            let dx = abs(point.x - px) * Geometry.aspect
            if dy < eps || dy + eps < dx * minTan { return index }
            px = point.x
            py = y
        }
        return -1
    }
}
