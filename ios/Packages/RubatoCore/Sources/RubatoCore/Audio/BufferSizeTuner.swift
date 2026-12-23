public final class BufferSizeTuner {
    private let minFrames: Int
    private let maxFrames: Int
    private let stepFrames: Int
    private let allowDecrease: Bool
    private let quietChecksBeforeDecrease: Int

    public private(set) var sizeFrames: Int
    private var lastUnderruns = -1
    private var quietChecks = 0
    private var settled = false

    public init(
        initialFrames: Int, minFrames: Int, maxFrames: Int, stepFrames: Int, allowDecrease: Bool,
        quietChecksBeforeDecrease: Int = 5
    ) {
        precondition(minFrames >= 1 && minFrames <= maxFrames, "bad bounds")
        precondition(stepFrames > 0, "step must be positive")
        self.minFrames = minFrames
        self.maxFrames = maxFrames
        self.stepFrames = stepFrames
        self.allowDecrease = allowDecrease
        self.quietChecksBeforeDecrease = quietChecksBeforeDecrease
        sizeFrames = min(max(initialFrames, minFrames), maxFrames)
    }

    public func onCheck(_ underrunCount: Int) -> Int? {
        let previous = lastUnderruns
        lastUnderruns = underrunCount
        if previous < 0 { return nil }
        let old = sizeFrames
        if underrunCount > previous {
            settled = true
            quietChecks = 0
            sizeFrames = min(sizeFrames + stepFrames, maxFrames)
        } else if allowDecrease && !settled {
            quietChecks += 1
            if quietChecks >= quietChecksBeforeDecrease {
                quietChecks = 0
                sizeFrames = max(sizeFrames - stepFrames, minFrames)
            }
        }
        return sizeFrames != old ? sizeFrames : nil
    }
}
