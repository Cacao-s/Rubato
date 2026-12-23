import Foundation

public enum Geometry {
    public static let version = 1
    public static let aspect = 16.0 / 9.0
    public static let topBand = 0.12
    public static let bottomBand = 0.88
    public static let noteRadius = 0.06
    public static let sweepEdge = 0.15
    public static let yTop = sweepEdge
    public static let yBot = 1.0 - sweepEdge
    public static let edgeMargin = 0.02
    public static let xMin = 0.054
    public static let xMax = 0.946
    public static let holdWidth = 0.07
    public static let lineWidth = 0.025
    public static let lineDotRadius = noteRadius * 0.5
    public static let tapOverlapEpsilon = 0.25
    public static let lineMinAngleDeg = 30.0
    public static let hitRadiusFactor = 1.3
    public static let hitRadius = noteRadius * hitRadiusFactor
    public static let pauseRight = 0.09
    public static let pauseBottom = 0.15
    public static let pauseClearance = hitRadius
    public static let defaultTPre = TPre.onePass

    public static func distance(_ x1: Double, _ y1: Double, _ x2: Double, _ y2: Double) -> Double {
        let dx = (x1 - x2) * aspect
        let dy = y1 - y2
        return (dx * dx + dy * dy).squareRoot()
    }

    public static func touchesPause(_ x: Double, _ y: Double, radius: Double = pauseClearance) -> Bool {
        let dx = max(0.0, (x - pauseRight) * aspect)
        let dy = max(0.0, y - pauseBottom)
        return dx * dx + dy * dy < radius * radius - 1e-12
    }

    public static func pauseClearX(_ y: Double, radius: Double = pauseClearance) -> Double {
        let dy = max(0.0, y - pauseBottom)
        if dy >= radius { return 0.0 }
        return pauseRight + (radius * radius - dy * dy).squareRoot() / aspect
    }
}

public enum TPre: Double, CaseIterable, Sendable {
    case onePass = 1.0
    case oneAndHalfPasses = 1.5
    case twoPasses = 2.0

    public var passes: Double { rawValue }
}
