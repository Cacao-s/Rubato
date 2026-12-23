import RubatoCore

final class PlaybackClock: SongClock, Sendable {
    static let frameBias: Int64 = 1 << 24

    struct Position {
        var outputFrames: Double
        var heardAtNanos: Int64
    }

    private struct State {
        var snapshot: ClockSnapshot
        var baseUs: Int64
        var map: SpeedMap?
        var model: AudioClockModel
        var generation = 0

        func lineTimeAt(_ nanoTime: Int64) -> Int64 { max(baseUs, snapshot.songTimeAt(nanoTime)) }
    }

    private let state: Locked<State>
    private let nanoClock: @Sendable () -> Int64
    private let position: @Sendable (Int) -> Position?

    init(
        sampleRate: Int, startUs: Int64, nanoClock: @escaping @Sendable () -> Int64,
        position: @escaping @Sendable (_ generation: Int) -> Position?
    ) {
        let config = AudioClockModel.Config(stablePollNanos: 1_000_000_000, initializingTimeoutNanos: 3_600_000_000_000)
        self.nanoClock = nanoClock
        self.position = position
        state = Locked(
            State(
                snapshot: .frozen(startUs), baseUs: startUs, map: nil,
                model: AudioClockModel(sampleRate: sampleRate, config: config)))
    }

    var isLocked: Bool {
        let now = nanoClock()
        return state.withLock {
            poll(&$0, now)
            return $0.snapshot.running
        }
    }

    func songTimeAt(_ nanoTime: Int64) -> Int64 {
        let now = nanoClock()
        return state.withLock {
            poll(&$0, now)
            let time = $0.lineTimeAt(nanoTime)
            return $0.map?.sourceUsAt(time) ?? time
        }
    }

    func start(generation: Int, baseUs: Int64, map: SpeedMap?) {
        let now = nanoClock()
        state.withLock {
            $0.generation = generation
            $0.baseUs = baseUs
            $0.map = map
            $0.model.start(baseSongUs: baseUs, nowNanos: now, startFrame: Self.frameBias)
            $0.snapshot = $0.model.snapshot
        }
    }

    func startOnSystemClock() {
        let now = nanoClock()
        state.withLock {
            $0.model.pause(nowNanos: now)
            $0.snapshot = .running(now, $0.baseUs)
        }
    }

    func pause() {
        let now = nanoClock()
        state.withLock {
            let time = $0.lineTimeAt(now)
            $0.model.pause(nowNanos: now)
            $0.snapshot = .frozen(time)
        }
    }

    func deviationUs() -> Int64? {
        let now = nanoClock()
        return state.withLock { state in
            guard state.snapshot.running, let observed = position(state.generation) else { return nil }
            let actual = state.baseUs + Int64(observed.outputFrames * 1_000_000 / Double(state.model.sampleRate))
                + (now - observed.heardAtNanos) / 1_000
            return state.snapshot.songTimeAt(now) - actual
        }
    }

    private func poll(_ state: inout State, _ now: Int64) {
        guard now >= state.model.nextPollAtNanos else { return }
        let observed = position(state.generation)
        let frame = observed.map { Int64($0.outputFrames.rounded()) }
        state.model.onPoll(
            nowNanos: now,
            timestamp: observed.map { .init(framePosition: Self.frameBias + frame!, nanoTime: $0.heardAtNanos) },
            headPosition: max(frame ?? 0, 0))
        state.snapshot = state.model.snapshot
    }
}
