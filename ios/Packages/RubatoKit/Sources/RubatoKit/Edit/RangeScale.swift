import RubatoCore

/// Maps song time to the x of a range control and back. Both edges keep a margin for the handles.
public struct RangeScale: Equatable, Sendable {
    public static let stepMs: Int64 = 1_000

    public let left: Double
    public let width: Double

    public init(totalWidth: Double, inset: Double) {
        left = min(max(inset, 0), totalWidth / 2)
        width = max(totalWidth - 2 * left, 1)
    }

    public func x(of ms: Int64, maxMs: Int64) -> Double { left + Double(ms) / Double(max(maxMs, 1)) * width }

    /// The time under a finger, in whole seconds.
    public func ms(at x: Double, maxMs: Int64) -> Int64 {
        (min(max((x - left) / width, 0), 1) * Double(maxMs) / Double(Self.stepMs)).roundToLong() * Self.stepMs
    }
}
