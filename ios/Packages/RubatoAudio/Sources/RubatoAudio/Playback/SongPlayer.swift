import RubatoCore

@MainActor
public protocol SongPlayer: AnyObject, Sendable, SongClock {
    var hasAudio: Bool { get }
    var isPlaying: Bool { get }
    var isClockLocked: Bool { get }
    var speed: Float { get set }

    func playFrom(_ songUs: Int64)
    func pause()
    func release()
}

@MainActor
public final class SilentSongPlayer: SongPlayer {
    private struct Line {
        var originUs: Int64
        var speed: Double
        var elapsed: ClockSnapshot
    }

    private let nanoClock: @Sendable () -> Int64
    private let line = Locked(Line(originUs: 0, speed: 1, elapsed: .frozen(0)))

    public var speed: Float = 1

    public init(nanoClock: @escaping @Sendable () -> Int64 = { HostClock.nanoTime() }) {
        self.nanoClock = nanoClock
    }

    public var hasAudio: Bool { false }
    public var isPlaying: Bool { line.withLock { $0.elapsed.running } }
    public var isClockLocked: Bool { isPlaying }

    public nonisolated func songTimeAt(_ nanoTime: Int64) -> Int64 {
        let current = line.withLock { $0 }
        let elapsed = current.elapsed.songTimeAt(nanoTime)
        return current.originUs + (current.speed == 1 ? elapsed : Int64(Double(elapsed) * current.speed))
    }

    public func playFrom(_ songUs: Int64) {
        let next = Line(originUs: songUs, speed: Double(speed), elapsed: .running(nanoClock(), 0))
        line.withLock { $0 = next }
    }

    public func pause() {
        let now = nanoClock()
        line.withLock { $0.elapsed = .frozen($0.elapsed.songTimeAt(now)) }
    }

    public func release() { pause() }
}
