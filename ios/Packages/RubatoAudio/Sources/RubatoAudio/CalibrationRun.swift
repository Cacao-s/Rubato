import RubatoCore

@MainActor
public final class CalibrationRun {
    private static let sampleRate = 48_000

    public private(set) var device: OutputDevice?

    private let host: AudioEngineHost
    private let onInterrupted: @MainActor (AudioInterruptionMonitor.Reason) -> Void
    private var monitor: AudioInterruptionMonitor!
    private var player: MusicPlayer?

    public convenience init(onInterrupted: @escaping @MainActor (AudioInterruptionMonitor.Reason) -> Void) {
        self.init(host: AudioEngineHost(), session: SystemAudioSession.shared, onInterrupted: onInterrupted)
    }

    init(
        host: AudioEngineHost, session: any AudioSessionControlling,
        onInterrupted: @escaping @MainActor (AudioInterruptionMonitor.Reason) -> Void
    ) {
        self.host = host
        self.onInterrupted = onInterrupted
        monitor = AudioInterruptionMonitor(session: session) { [weak self] in self?.handle($0.reason) }
        host.onStopped = { [weak self] cause in
            if cause == .configurationChange && self?.player?.isPlaying == true { self?.monitor.onOutputStopped() }
        }
    }

    public var isClockLocked: Bool { player?.isClockLocked == true }

    public func start() throws {
        monitor.start()
        do {
            try monitor.requestFocus()
        } catch {
            monitor.stop()
            throw error
        }
        device = monitor.currentOutput
        let pcm = DecodedPcm(sampleRate: Self.sampleRate, startFrame: 0, samples: CalibrationTrack.render(sampleRate: Self.sampleRate))
        let player = MusicPlayer(pcm, envelope: .none, host: host)
        self.player = player
        player.playFrom(0)
    }

    public func songTimeMs(_ nanoTime: Int64) -> Double { Double(player?.songTimeAt(nanoTime) ?? 0) / 1000 }

    public func release() {
        player?.release()
        player = nil
        monitor.stop()
    }

    private func handle(_ reason: AudioInterruptionMonitor.Reason) {
        player?.pause()
        onInterrupted(reason)
    }
}
