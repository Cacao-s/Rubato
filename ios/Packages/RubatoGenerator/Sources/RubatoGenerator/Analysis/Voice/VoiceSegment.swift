public struct VoiceSegment: Equatable, Sendable {
    public var startMs: Int
    public var endMs: Int
    public var vocal: Bool
    public var confidence: Float

    public init(startMs: Int, endMs: Int, vocal: Bool, confidence: Float) {
        self.startMs = startMs
        self.endMs = endMs
        self.vocal = vocal
        self.confidence = confidence
    }
}
