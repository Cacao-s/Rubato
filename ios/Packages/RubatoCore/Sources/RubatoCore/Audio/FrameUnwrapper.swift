public final class FrameUnwrapper {
    private static let wrap: Int64 = 1 << 32
    private static let half: Int64 = 1 << 31
    private static let mask: Int64 = wrap - 1

    private var last: Int64

    public init(start: Int64 = 0) { last = start }

    public var value: Int64 { last }

    public func reset(_ start: Int64 = 0) { last = start }

    public func unwrap(_ raw: Int64) -> Int64 {
        let low = raw & Self.mask
        let lastLow = last & Self.mask
        var high = last - lastLow
        let diff = low - lastLow
        if diff < -Self.half {
            high += Self.wrap
        } else if diff > Self.half && high >= Self.wrap {
            high -= Self.wrap
        }
        last = high + low
        return last
    }
}
