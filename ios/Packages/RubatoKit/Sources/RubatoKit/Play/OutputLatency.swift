/// How much later than the clock a player hears and touches, and what that number comes from.
public struct OutputLatency: Equatable, Sendable {
    public enum Basis: Sendable {
        case measured
        /// The default for this kind of output.
        case preset
        /// No sound: only the touch counts.
        case touchOnly
    }

    public let offsetMs: Int
    public let basis: Basis

    public init(offsetMs: Int, basis: Basis) {
        self.offsetMs = offsetMs
        self.basis = basis
    }
}
