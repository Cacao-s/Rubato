import AVFoundation
import ImageIO
import RubatoAudio
import RubatoCore

/// Songs through RubatoAudio.
public struct LiveSongDecoder: SongDecoding {
    public init() {}

    public func decode(
        _ url: URL, startUs: Int64, endUs: Int64, onProgress: @escaping @Sendable (Float) -> Void
    ) async throws -> DecodedPcm {
        try await translating {
            try await AudioFileDecoder().decode(
                source: .contentUri(url), startUs: startUs, endUs: endUs, onProgress: onProgress)
        }
    }

    public func excerpt(_ url: URL, startUs: Int64, endUs: Int64) async throws -> DecodedPcm {
        try await translating {
            try await AudioFileDecoder().excerpt(source: .contentUri(url), startUs: startUs, endUs: endUs)
        }
    }

    public func waveform(
        _ url: URL, durationMs: Int64, buckets: Int, onPeaks: @escaping @Sendable (_ peaks: [Float], _ progress: Float) -> Void
    ) async throws {
        let progress = Locked(Float(0))
        let request = WaveformRequest(fromMs: 0, toMs: durationMs, buckets: buckets) { onPeaks($0, progress.withLock { $0 }) }
        try await translating {
            try await AudioFileDecoder().waveform(source: .contentUri(url), request) { value in progress.withLock { $0 = value } }
        }
    }

    public func info(_ url: URL) async throws -> SongFileInfo {
        let tags = try await translating { try await SongTags.load(.contentUri(url)) }
        return SongFileInfo(title: tags.title, artist: tags.artist, durationMs: tags.durationMs)
    }

    public func cover(_ url: URL, maxEdge: Int) async -> CGImage? {
        guard let data = try? await SongTags.load(.contentUri(url)).artwork,
            let source = CGImageSourceCreateWithData(data as CFData, nil)
        else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: maxEdge,
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }

    private func translating<T>(_ work: () async throws -> T) async throws -> T {
        do {
            return try await work()
        } catch let error as RubatoAudio.SongUnavailableException {
            throw SongUnavailableException(error.description)
        } catch let error as RubatoAudio.AudioDecodeException {
            throw AudioDecodeException(error.description)
        } catch is UnsupportedAudioException {
            throw UnsupportedSongException()
        } catch is ProtectedAudioException {
            throw ProtectedSongException()
        }
    }
}

@MainActor
public final class LiveAudioSystem: AudioSystem {
    private let tracker = OutputDeviceTracker()
    private var watcher: AudioInterruptionMonitor?

    public init() {}

    public var currentOutput: OutputDevice? { tracker.current() }

    /// iOS does not tell without CallKit; during a call `GameAudio.playFrom` returns false instead.
    public var inCall: Bool { false }

    public var isSilent: Bool {
        #if os(iOS)
            AVAudioSession.sharedInstance().outputVolume == 0
        #else
            false
        #endif
    }

    public func player(_ pcm: DecodedPcm?) -> any SongPlayer {
        guard let pcm else { return LiveSongPlayer(SilentSongPlayer(), focus: nil) }
        return LiveSongPlayer(MusicPlayer(pcm), focus: watcher ?? AudioInterruptionMonitor { _ in })
    }

    public func gameAudio(
        _ pcm: DecodedPcm?, envelope: GainEnvelope, options: PlayOptions, hitSoundFile: URL?,
        onInterrupted: @escaping InterruptionHandler
    ) -> any GameAudio {
        LiveGameAudio(pcm, envelope: envelope, options: options, hitSoundFile: hitSoundFile, onInterrupted: onInterrupted)
    }

    public func calibration(onInterrupted: @escaping InterruptionHandler) -> any CalibrationAudio {
        LiveCalibrationAudio(onInterrupted: onInterrupted)
    }

    public func watchInterruptions(_ handler: @escaping InterruptionHandler) {
        watcher?.stop()
        let monitor = AudioInterruptionMonitor { handler(AudioInterruption($0)) }
        monitor.start()
        watcher = monitor
    }
}

extension AudioInterruption {
    init(_ interruption: AudioInterruptionMonitor.Interruption) {
        self.init(AudioInterruptionReason(interruption.reason), output: interruption.output)
    }
}

extension AudioInterruptionReason {
    init(_ reason: AudioInterruptionMonitor.Reason) {
        self =
            switch reason {
            case .focusLoss, .hostPaused, .mediaServicesReset: .focusLoss
            case .focusLossTransient: .focusLossTransient
            case .becomingNoisy: .becomingNoisy
            case .outputChanged: .outputChanged
            }
    }
}

@MainActor
protocol AudioFocus: AnyObject {
    func requestFocus() throws
    func abandonFocus()
}

extension AudioInterruptionMonitor: AudioFocus {}

@MainActor
final class LiveSongPlayer: SongPlayer {
    private let player: any RubatoAudio.SongPlayer
    private let focus: (any AudioFocus)?

    init(_ player: any RubatoAudio.SongPlayer, focus: (any AudioFocus)?) {
        self.player = player
        self.focus = focus
    }

    var isClockLocked: Bool { player.isClockLocked }
    var speed: Float {
        get { player.speed }
        set { player.speed = newValue }
    }
    func playFrom(_ songUs: Int64) -> Bool {
        if !player.isPlaying {
            do { try focus?.requestFocus() } catch { return false }
        }
        player.playFrom(songUs)
        return true
    }
    func pause() { player.pause() }
    func release() {
        player.release()
        focus?.abandonFocus()
    }
    func songTimeAt(_ nanoTime: Int64) -> Int64 { player.songTimeAt(nanoTime) }
}

@MainActor
private final class LiveGameAudio: GameAudio {
    private let audio: RubatoAudio.GameAudio

    init(
        _ pcm: DecodedPcm?, envelope: GainEnvelope, options: PlayOptions, hitSoundFile: URL?,
        onInterrupted: @escaping InterruptionHandler
    ) {
        audio = RubatoAudio.GameAudio(pcm, envelope: envelope) { onInterrupted(AudioInterruption($0)) }
        audio.hitSounds.enabled = options.hitSound
        audio.hitSounds.playOnBluetooth = options.hitOnBluetooth
        if let hitSoundFile { try? audio.hitSounds.loadSound(.filePath(hitSoundFile.path)) }
    }

    var hasMusic: Bool { audio.hasMusic }
    var outputDevice: OutputDevice? { audio.outputDevice }

    func playFrom(_ songUs: Int64) -> Bool {
        do {
            try audio.playFrom(songUs)
            return true
        } catch {
            return false
        }
    }

    func pause() { audio.pause() }
    func songTimeAt(_ nanoTime: Int64) -> Int64 { audio.songTimeAt(nanoTime) }
    func hit(_ gain: Float) { audio.hit(gain: gain) }
    func release() { audio.release() }
}

@MainActor
private final class LiveCalibrationAudio: CalibrationAudio {
    private let run: CalibrationRun

    init(onInterrupted: @escaping InterruptionHandler) {
        run = CalibrationRun { onInterrupted(AudioInterruption(AudioInterruptionReason($0))) }
    }

    var device: OutputDevice? { run.device }
    var isClockLocked: Bool { run.isClockLocked }

    func start() -> Bool {
        do {
            try run.start()
            return true
        } catch {
            return false
        }
    }

    func songTimeMs(_ nanoTime: Int64) -> Double { run.songTimeMs(nanoTime) }
    func release() { run.release() }
}
