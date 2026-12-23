public let maxTouchPoints = 10

public final class TouchTestSession {
    public private(set) var current = 0
    public private(set) var max = 0

    public init() {}

    public var active: Bool { current > 0 }

    public var finished: Bool { max > 0 && current == 0 }

    public func onPointerCount(_ count: Int) {
        current = Swift.max(count, 0)
        if current > max { max = Swift.min(current, maxTouchPoints) }
    }

    public func reset() {
        current = 0
        max = 0
    }
}

public func normalizedTouchMax(_ count: Int) -> Int? {
    count >= 1 ? min(count, maxTouchPoints) : nil
}
