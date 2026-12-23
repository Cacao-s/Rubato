import RubatoCore

@MainActor
public final class MusicPlayer: SongPlayer {
    private static let maxRecoveries = 3

    private let sampleRate: Int
    private let host: AudioEngineHost
    private let renderer: MusicRenderer
    private let clock: PlaybackClock
    private var generation = 0
    private var recoveries = 0
    private var released = false

    public var speed: Float = 1
    public private(set) var hasAudio = true
    public private(set) var isPlaying = false

    public convenience init(_ pcm: DecodedPcm, envelope: GainEnvelope = .none) {
        let host = AudioEngineHost()
        self.init(pcm, envelope: envelope, host: host)
        host.onStopped = { [weak self] _ in self?.recover() }
        host.prepare()
    }

    init(_ pcm: DecodedPcm, envelope: GainEnvelope, host: AudioEngineHost) {
        let renderer = MusicRenderer(pcm, envelope: envelope)
        sampleRate = pcm.sampleRate
        self.host = host
        self.renderer = renderer
        let outputLatency = host.outputLatency
        clock = PlaybackClock(sampleRate: pcm.sampleRate, startUs: pcm.startUs, nanoClock: host.nanoClock) { [host] generation in
            guard let observed = renderer.observation, observed.generation == generation else { return nil }
            return Self.position(observed, host.chain(), sampleRate: renderer.sampleRate, outputLatency: outputLatency())
        }
        host.setMusic(renderer)
    }

    public var isClockLocked: Bool { clock.isLocked }

    public nonisolated func songTimeAt(_ nanoTime: Int64) -> Int64 { clock.songTimeAt(nanoTime) }

    public nonisolated func clockDeviationUs() -> Int64? { clock.deviationUs() }

    public func playFrom(_ songUs: Int64) {
        recoveries = 0
        start(songUs)
    }

    public func pause() {
        guard !released, isPlaying else { return }
        generation += 1
        clock.pause()
        renderer.silence(generation: generation)
        host.stop(.music)
        isPlaying = false
    }

    public func release() {
        guard !released else { return }
        pause()
        released = true
        host.tearDown()
    }

    private func start(_ songUs: Int64) {
        precondition(!released, "player released")
        generation += 1
        isPlaying = true
        let startFrame = usToFrames(songUs, sampleRate)
        let map = speed == 1 ? nil : SpeedMap(startSourceFrame: startFrame, speed: Double(speed), sampleRate: sampleRate)
        clock.start(generation: generation, baseUs: map == nil ? framesToUs(startFrame, sampleRate) : 0, map: map)
        guard hasAudio else { return clock.startOnSystemClock() }
        do {
            try host.start(.music, speed: speed)
            renderer.play(generation: generation, startFrame: startFrame)
        } catch {
            hasAudio = false
            clock.startOnSystemClock()
        }
    }

    private func recover() {
        guard isPlaying, !released else { return }
        recoveries += 1
        if recoveries > Self.maxRecoveries { hasAudio = false }
        start(songTimeAt(host.nanoClock()))
    }

    private nonisolated static func position(
        _ observed: MusicRenderer.Observation, _ chain: AudioEngineHost.Chain, sampleRate: Int, outputLatency: Double
    ) -> PlaybackClock.Position {
        let elapsed = (observed.sampleTime - observed.chainStart) / chain.outputRate - chain.latency
        return PlaybackClock.Position(
            outputFrames: elapsed * Double(sampleRate) - Double(observed.segmentIndex) / chain.speed,
            heardAtNanos: observed.hostNanos + Int64(outputLatency * 1_000_000_000))
    }
}
