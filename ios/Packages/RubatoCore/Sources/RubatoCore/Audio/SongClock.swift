public protocol SongClock {
    func songTimeAt(_ nanoTime: Int64) -> Int64
}

public struct AnySongClock: SongClock, Sendable {
    private let body: @Sendable (Int64) -> Int64

    public init(_ body: @escaping @Sendable (Int64) -> Int64) { self.body = body }

    public func songTimeAt(_ nanoTime: Int64) -> Int64 { body(nanoTime) }
}

public struct ClockSnapshot: SongClock, Sendable {
    public let running: Bool
    private let anchorNanos: Int64
    private let anchorSongUs: Int64
    private let correctionUs: Int64
    private let correctionStartNanos: Int64
    private let slewUsPerSecond: Int64

    private init(
        running: Bool, anchorNanos: Int64, anchorSongUs: Int64, correctionUs: Int64,
        correctionStartNanos: Int64, slewUsPerSecond: Int64
    ) {
        self.running = running
        self.anchorNanos = anchorNanos
        self.anchorSongUs = anchorSongUs
        self.correctionUs = correctionUs
        self.correctionStartNanos = correctionStartNanos
        self.slewUsPerSecond = slewUsPerSecond
    }

    public func songTimeAt(_ nanoTime: Int64) -> Int64 {
        if !running { return anchorSongUs }
        return anchorSongUs + (nanoTime - anchorNanos) / 1_000 + correctionAt(nanoTime)
    }

    public func correctionAt(_ nanoTime: Int64) -> Int64 {
        if correctionUs == 0 { return 0 }
        let elapsed = nanoTime - correctionStartNanos
        if elapsed <= 0 { return correctionUs }
        let remaining = abs(correctionUs) - elapsed / 1_000 * slewUsPerSecond / 1_000_000
        if remaining <= 0 { return 0 }
        return correctionUs > 0 ? remaining : -remaining
    }

    public func withCorrection(_ correctionUs: Int64, startNanos: Int64, slewUsPerSecond: Int64) -> ClockSnapshot {
        precondition(running, "frozen clock has no line to correct")
        return ClockSnapshot(
            running: true, anchorNanos: anchorNanos, anchorSongUs: anchorSongUs, correctionUs: correctionUs,
            correctionStartNanos: startNanos, slewUsPerSecond: slewUsPerSecond)
    }

    public static func frozen(_ songUs: Int64) -> ClockSnapshot {
        ClockSnapshot(
            running: false, anchorNanos: 0, anchorSongUs: songUs, correctionUs: 0, correctionStartNanos: 0,
            slewUsPerSecond: 0)
    }

    public static func running(_ anchorNanos: Int64, _ anchorSongUs: Int64) -> ClockSnapshot {
        ClockSnapshot(
            running: true, anchorNanos: anchorNanos, anchorSongUs: anchorSongUs, correctionUs: 0,
            correctionStartNanos: 0, slewUsPerSecond: 0)
    }
}
