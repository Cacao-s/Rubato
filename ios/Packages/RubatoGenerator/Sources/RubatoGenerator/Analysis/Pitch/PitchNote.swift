public struct PitchNote: Equatable, Sendable {
    public var startMs: Int
    public var endMs: Int
    public var midi: Int
    public var amplitude: Float

    public init(startMs: Int, endMs: Int, midi: Int, amplitude: Float) {
        self.startMs = startMs
        self.endMs = endMs
        self.midi = midi
        self.amplitude = amplitude
    }
}
