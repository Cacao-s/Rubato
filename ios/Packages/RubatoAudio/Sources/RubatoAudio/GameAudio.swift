import RubatoCore

@MainActor
public final class GameAudio: SongClock {
    public let player: any SongPlayer
    public let hitSounds: HitSoundPlayer

    private let host: AudioEngineHost
    private let clock: any SongClock & Sendable
    private let onInterrupted: @MainActor (AudioInterruptionMonitor.Interruption) -> Void
    private var monitor: AudioInterruptionMonitor!

    public convenience init(
        _ pcm: DecodedPcm?,
        envelope: GainEnvelope = .none,
        onInterrupted: @escaping @MainActor (AudioInterruptionMonitor.Interruption) -> Void
    ) {
        self.init(pcm, envelope: envelope, host: AudioEngineHost(), session: SystemAudioSession.shared, onInterrupted: onInterrupted)
    }

    init(
        _ pcm: DecodedPcm?, envelope: GainEnvelope, host: AudioEngineHost, session: any AudioSessionControlling,
        onInterrupted: @escaping @MainActor (AudioInterruptionMonitor.Interruption) -> Void
    ) {
        self.host = host
        self.onInterrupted = onInterrupted
        let player: any SongPlayer = if let pcm {
            MusicPlayer(pcm, envelope: envelope, host: host)
        } else {
            SilentSongPlayer(nanoClock: host.nanoClock)
        }
        self.player = player
        clock = player
        hitSounds = HitSoundPlayer(host: host)
        monitor = AudioInterruptionMonitor(session: session) { [weak self] in self?.handle($0) }
        host.onStopped = { [weak self] in self?.handleStop($0) }
        monitor.start()
        hitSounds.output = monitor.currentOutput?.kind
        host.prepare()
    }

    public var hasMusic: Bool { player.hasAudio }
    public var outputDevice: OutputDevice? { monitor.currentOutput }
    public var isPlaying: Bool { player.isPlaying }
    public var isClockLocked: Bool { player.isClockLocked }

    public nonisolated func songTimeAt(_ nanoTime: Int64) -> Int64 { clock.songTimeAt(nanoTime) }

    public func playFrom(_ songUs: Int64) throws {
        try monitor.requestFocus()
        hitSounds.output = monitor.currentOutput?.kind
        hitSounds.start()
        player.playFrom(songUs)
    }

    public func pause() {
        player.pause()
        hitSounds.stop()
    }

    public func hit(gain: Float = 1) { hitSounds.hit(gain: gain) }

    public func onHostPaused() { monitor.onHostPaused() }

    public func release() {
        player.release()
        hitSounds.release()
        monitor.stop()
    }

    private func handle(_ interruption: AudioInterruptionMonitor.Interruption) {
        hitSounds.output = interruption.output?.kind
        if player.isPlaying { pause() }
        onInterrupted(interruption)
    }

    private func handleStop(_ cause: AudioEngineHost.StopCause) {
        if cause == .configurationChange && player.isPlaying { monitor.onOutputStopped() }
    }
}
