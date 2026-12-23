public final class AudioClockModel: SongClock {
    public struct Config: Sendable {
        public var initialPollNanos: Int64
        public var stablePollNanos: Int64
        public var errorPollNanos: Int64
        public var initializingTimeoutNanos: Int64
        public var snapThresholdUs: Int64
        public var slewUsPerSecond: Int64
        public var maxTimestampOffsetUs: Int64
        public var startupGlitchToleranceUs: Int64
        public var headPositionLatencyUs: Int64

        public init(
            initialPollNanos: Int64 = 10_000_000, stablePollNanos: Int64 = 10_000_000_000,
            errorPollNanos: Int64 = 500_000_000, initializingTimeoutNanos: Int64 = 500_000_000,
            snapThresholdUs: Int64 = 30_000, slewUsPerSecond: Int64 = 10_000,
            maxTimestampOffsetUs: Int64 = 5_000_000, startupGlitchToleranceUs: Int64 = 100_000,
            headPositionLatencyUs: Int64 = 0
        ) {
            self.initialPollNanos = initialPollNanos
            self.stablePollNanos = stablePollNanos
            self.errorPollNanos = errorPollNanos
            self.initializingTimeoutNanos = initializingTimeoutNanos
            self.snapThresholdUs = snapThresholdUs
            self.slewUsPerSecond = slewUsPerSecond
            self.maxTimestampOffsetUs = maxTimestampOffsetUs
            self.startupGlitchToleranceUs = startupGlitchToleranceUs
            self.headPositionLatencyUs = headPositionLatencyUs
        }
    }

    public enum State: CaseIterable, Sendable {
        case idle
        case initializing
        case timestamp
        case advancing
        case noTimestamp
        case error
    }

    public struct Timestamp: Equatable, Sendable {
        public var framePosition: Int64
        public var nanoTime: Int64

        public init(framePosition: Int64, nanoTime: Int64) {
            self.framePosition = framePosition
            self.nanoTime = nanoTime
        }
    }

    public let sampleRate: Int
    private let config: Config

    public private(set) var state: State = .idle
    public private(set) var snapshot = ClockSnapshot.frozen(0)
    public private(set) var nextPollAtNanos = Int64.max

    private var baseSongUs: Int64 = 0
    private var startFrame: Int64 = 0
    private var startNanos: Int64 = 0
    private let timestampFrames = FrameUnwrapper()
    private let headFrames = FrameUnwrapper()
    private var pollingResetAtNanos: Int64 = 0
    private var initialTimestampFrame: Int64 = 0
    private var hasTimestampLine = false

    public init(sampleRate: Int, config: Config = Config()) {
        self.sampleRate = sampleRate
        self.config = config
    }

    public func songTimeAt(_ nanoTime: Int64) -> Int64 { snapshot.songTimeAt(nanoTime) }

    public func start(baseSongUs: Int64, nowNanos: Int64, startFrame: Int64 = 0) {
        self.baseSongUs = baseSongUs
        self.startFrame = startFrame
        startNanos = nowNanos
        timestampFrames.reset(startFrame)
        headFrames.reset(0)
        hasTimestampLine = false
        snapshot = ClockSnapshot.frozen(baseSongUs)
        restartPolling(nowNanos)
        nextPollAtNanos = nowNanos
    }

    public func pause(nowNanos: Int64) {
        snapshot = ClockSnapshot.frozen(snapshot.songTimeAt(nowNanos))
        state = .idle
        nextPollAtNanos = Int64.max
    }

    public func onPoll(nowNanos: Int64, timestamp: Timestamp?, headPosition: Int64) {
        if state == .idle { return }
        let head = headFrames.unwrap(headPosition)

        var accepted = false
        var rejected = false
        var frame: Int64 = 0
        if let timestamp, timestamp.nanoTime >= pollingResetAtNanos {
            let previous = timestampFrames.value
            frame = timestampFrames.unwrap(timestamp.framePosition) - startFrame
            let offTimeUs = abs(timestamp.nanoTime - nowNanos) / 1_000
            let offHeadUs = abs(framesToUs(frame - head, sampleRate))
            let aheadOfElapsedUs = framesToUs(frame, sampleRate) - (timestamp.nanoTime - startNanos) / 1_000
            if offTimeUs > config.maxTimestampOffsetUs
                || offHeadUs > config.maxTimestampOffsetUs
                || aheadOfElapsedUs > config.startupGlitchToleranceUs
            {
                rejected = true
                timestampFrames.reset(previous)
            } else {
                accepted = true
            }
        }

        switch state {
        case .initializing:
            if accepted {
                initialTimestampFrame = frame
                state = .timestamp
            } else if nowNanos - pollingResetAtNanos > config.initializingTimeoutNanos {
                state = .noTimestamp
            }
        case .timestamp:
            if accepted {
                if frame > initialTimestampFrame { state = .advancing }
            } else {
                restartPolling(nowNanos)
            }
        case .advancing:
            if !accepted { restartPolling(nowNanos) }
        case .noTimestamp, .error:
            if accepted { restartPolling(nowNanos) }
        case .idle:
            break
        }
        if rejected { state = .error }

        if state == .advancing && accepted {
            observe(timestamp!.nanoTime, baseSongUs + framesToUs(frame, sampleRate), nowNanos)
            hasTimestampLine = true
        } else if !hasTimestampLine && (state == .noTimestamp || state == .error) && head > 0 {
            observe(nowNanos, baseSongUs + framesToUs(head, sampleRate) - config.headPositionLatencyUs, nowNanos)
        }

        switch state {
        case .initializing, .timestamp: nextPollAtNanos = nowNanos + config.initialPollNanos
        case .advancing, .noTimestamp: nextPollAtNanos = nowNanos + config.stablePollNanos
        case .error: nextPollAtNanos = nowNanos + config.errorPollNanos
        case .idle: nextPollAtNanos = Int64.max
        }
    }

    private func restartPolling(_ nowNanos: Int64) {
        state = .initializing
        pollingResetAtNanos = nowNanos
    }

    private func observe(_ obsNanos: Int64, _ obsSongUs: Int64, _ nowNanos: Int64) {
        let target = ClockSnapshot.running(obsNanos, obsSongUs)
        if !snapshot.running {
            snapshot = target
            return
        }
        let error = snapshot.songTimeAt(nowNanos) - target.songTimeAt(nowNanos)
        snapshot =
            abs(error) >= config.snapThresholdUs
            ? target
            : target.withCorrection(error, startNanos: nowNanos, slewUsPerSecond: config.slewUsPerSecond)
    }
}
