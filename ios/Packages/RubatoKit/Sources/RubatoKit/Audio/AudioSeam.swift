import CoreGraphics
import Foundation
import RubatoCore

/// The clock every audio, touch and frame time is measured on: `mach_absolute_time` in nanoseconds,
/// the same base as `UITouch.timestamp` and `CADisplayLink.timestamp`.
public enum HostClock {
    public static func now() -> Int64 { Int64(clock_gettime_nsec_np(CLOCK_UPTIME_RAW)) }

    public static func nanos(fromTimestamp seconds: TimeInterval) -> Int64 { Int64(seconds * 1_000_000_000) }
}

/// What a song file says about itself.
public struct SongFileInfo: Equatable, Sendable {
    public var title: String?
    public var artist: String?
    public var durationMs: Int64

    public init(title: String?, artist: String?, durationMs: Int64) {
        self.title = title
        self.artist = artist
        self.durationMs = durationMs
    }
}

/// The song is not there, or the app may not read it.
public struct SongUnavailableException: Error, Equatable {
    public let message: String
    public init(_ message: String) { self.message = message }
}

/// The song is there but cannot be decoded.
public struct AudioDecodeException: Error, Equatable {
    public let message: String
    public init(_ message: String) { self.message = message }
}

/// The song is in a format the app does not play.
public struct UnsupportedSongException: Error, Equatable {
    public init() {}
}

/// The song is copy-protected, like an Apple Music download.
public struct ProtectedSongException: Error, Equatable {
    public init() {}
}

/// Reads songs. Implementations run off the main actor and stop when the task is cancelled.
public protocol SongDecoding: Sendable {
    /// Throws `SongUnavailableException`, `AudioDecodeException` or `CancellationError`.
    func decode(
        _ url: URL, startUs: Int64, endUs: Int64, onProgress: @escaping @Sendable (Float) -> Void
    ) async throws -> DecodedPcm

    /// A piece of any song, fast, for listening only: `decode` is the exact one. Throws like it.
    func excerpt(_ url: URL, startUs: Int64, endUs: Int64) async throws -> DecodedPcm

    /// Peaks of the whole song, filling up while it is being read, and how much of it is done. Throws like `decode`.
    func waveform(
        _ url: URL, durationMs: Int64, buckets: Int, onPeaks: @escaping @Sendable (_ peaks: [Float], _ progress: Float) -> Void
    ) async throws

    /// Throws `UnsupportedSongException`, `ProtectedSongException`, `AudioDecodeException` or `SongUnavailableException`.
    func info(_ url: URL) async throws -> SongFileInfo

    func cover(_ url: URL, maxEdge: Int) async -> CGImage?
}

public enum AudioInterruptionReason: Sendable {
    case focusLoss
    case focusLossTransient
    case becomingNoisy
    case outputChanged
}

public struct AudioInterruption: Equatable, Sendable {
    public let reason: AudioInterruptionReason
    public let output: OutputDevice?

    public init(_ reason: AudioInterruptionReason, output: OutputDevice? = nil) {
        self.reason = reason
        self.output = output
    }
}

/// Plays one song, or keeps time silently when there is none.
@MainActor public protocol SongPlayer: AnyObject, Sendable {
    var isClockLocked: Bool { get }
    var speed: Float { get set }
    /// False when the system does not give the app its sound, for example during a call.
    func playFrom(_ songUs: Int64) -> Bool
    func pause()
    func release()
    /// The song time heard at a `HostClock` time, in microseconds.
    func songTimeAt(_ nanoTime: Int64) -> Int64
}

/// Everything a played game needs: the song, the hit sounds, and the audio session.
@MainActor public protocol GameAudio: AnyObject, Sendable {
    var hasMusic: Bool { get }
    var outputDevice: OutputDevice? { get }
    /// False when the system does not give the app its sound, for example during a call.
    func playFrom(_ songUs: Int64) -> Bool
    func pause()
    func songTimeAt(_ nanoTime: Int64) -> Int64
    func hit(_ gain: Float)
    func release()
}

/// A calibration run: a metronome plus the audio session.
@MainActor public protocol CalibrationAudio: AnyObject, Sendable {
    var device: OutputDevice? { get }
    var isClockLocked: Bool { get }
    func start() -> Bool
    func songTimeMs(_ nanoTime: Int64) -> Double
    func release()
}

public typealias InterruptionHandler = @MainActor (AudioInterruption) -> Void

@MainActor public protocol AudioSystem: AnyObject {
    var currentOutput: OutputDevice? { get }
    var inCall: Bool { get }
    var isSilent: Bool { get }
    /// `pcm` nil gives a player that only keeps time.
    func player(_ pcm: DecodedPcm?) -> any SongPlayer
    func gameAudio(
        _ pcm: DecodedPcm?, envelope: GainEnvelope, options: PlayOptions, hitSoundFile: URL?,
        onInterrupted: @escaping InterruptionHandler
    ) -> any GameAudio
    func calibration(onInterrupted: @escaping InterruptionHandler) -> any CalibrationAudio
    /// Reports interruptions and changed outputs for as long as the app runs, whatever plays.
    func watchInterruptions(_ handler: @escaping InterruptionHandler)
}
