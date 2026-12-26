import CoreGraphics
import Foundation
import RubatoCore
import RubatoGenerator

@testable import RubatoKit

enum Repo {
    static let root = URL(fileURLWithPath: #filePath).appendingPathComponent("../../../../../../..").standardizedFileURL
    static let assets = AppResources(root: root.appendingPathComponent("android/app/src/main/assets"))
    static let shared = AppResources(root: root.appendingPathComponent("shared"))
}

final class TemporaryFolder {
    let url: URL

    init() throws {
        url = FileManager.default.temporaryDirectory.appendingPathComponent("rubato-kit-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
    }

    deinit { try? FileManager.default.removeItem(at: url) }

    func file(_ name: String, _ text: String = "") throws -> URL {
        let file = url.appendingPathComponent(name)
        try Data(text.utf8).write(to: file)
        return file
    }
}

func newDefaults() -> UserDefaults { UserDefaults(suiteName: "rubato-kit-\(UUID().uuidString)")! }

struct TimedOut: Error {
    let what: String
}

@MainActor
func waitUntil(_ what: String, _ condition: @MainActor () -> Bool) async throws {
    let deadline = ContinuousClock.now + .seconds(20)
    while !condition() {
        if ContinuousClock.now > deadline { throw TimedOut(what: what) }
        try await Task.sleep(for: .milliseconds(5))
    }
}

/// Songs described by what a file contains: `title|artist|durationMs`.
final class FakeDecoder: SongDecoding {
    struct Failures {
        var decode: (any Error)?
        var hold = false
    }

    let failures = Locked(Failures())
    let decoded = Locked<[ClosedRange<Int64>]>([])
    let excerpts = Locked<[ClosedRange<Int64>]>([])
    /// What a title sounds like; every other song is silent.
    let sounds = Locked<[String: Sound]>([:])

    struct Sound {
        var seed: UInt64
        /// How much later every moment comes than in another copy of the same seed.
        var laterMs: Int64 = 0

        func sample(_ ms: Int64) -> Int16 {
            let t = ms - laterMs
            guard t >= 0 else { return 0 }
            var cell = (UInt64(t / 70) &+ seed &* 7_919) &* 0x9E37_79B9_7F4A_7C15
            cell ^= cell >> 29
            return Int16(cell % 9_000) * (t % 2 == 0 ? 1 : -1)
        }
    }

    func decode(
        _ url: URL, startUs: Int64, endUs: Int64, onProgress: @escaping @Sendable (Float) -> Void
    ) async throws -> DecodedPcm {
        decoded.withLock { $0.append(startUs...endUs) }
        onProgress(0.5)
        while failures.withLock({ $0.hold }) { try await Task.sleep(for: .milliseconds(2)) }
        if let error = failures.withLock({ $0.decode }) { throw error }
        guard FileManager.default.fileExists(atPath: url.path) else { throw SongUnavailableException("gone") }
        let rate = 1_000
        let start = usToFrames(startUs, rate)
        let frames = Int(usToFrames(endUs, rate) - start)
        let title = (try? String(contentsOf: url, encoding: .utf8))?.split(separator: "|").first.map(String.init)
        guard let sound = title.flatMap({ title in sounds.withLock { $0[title] } }) else {
            return DecodedPcm(sampleRate: rate, startFrame: start, samples: [Int16](repeating: 0, count: frames * 2))
        }
        let samples = (0..<Int64(frames)).flatMap { frame -> [Int16] in
            let sample = sound.sample(start + frame)
            return [sample, sample]
        }
        return DecodedPcm(sampleRate: rate, startFrame: start, samples: samples)
    }

    func excerpt(_ url: URL, startUs: Int64, endUs: Int64) async throws -> DecodedPcm {
        excerpts.withLock { $0.append(startUs...endUs) }
        return try await decode(url, startUs: startUs, endUs: endUs) { _ in }
    }

    func waveform(
        _ url: URL, durationMs: Int64, buckets: Int, onPeaks: @escaping @Sendable (_ peaks: [Float], _ progress: Float) -> Void
    ) async throws {
        if let error = failures.withLock({ $0.decode }) { throw error }
        onPeaks([Float](repeating: 0.5, count: buckets / 2) + [Float](repeating: 0, count: buckets - buckets / 2), 0.5)
        while failures.withLock({ $0.hold }) { try await Task.sleep(for: .milliseconds(2)) }
        onPeaks([Float](repeating: 0.5, count: buckets), 1)
    }

    func info(_ url: URL) async throws -> SongFileInfo {
        guard let text = try? String(contentsOf: url, encoding: .utf8) else { throw SongUnavailableException("gone") }
        let parts = text.split(separator: "|", omittingEmptySubsequences: false).map(String.init)
        guard parts.count == 3, let duration = Int64(parts[2]) else { throw AudioDecodeException("not a song") }
        return SongFileInfo(title: parts[0], artist: parts[1], durationMs: duration)
    }

    func cover(_ url: URL, maxEdge: Int) async -> CGImage? { nil }
}

@MainActor
final class FakePlayer: SongPlayer {
    let hasPcm: Bool
    var isClockLocked = true
    var speed: Float = 1
    var songUs: Int64 = 0
    /// When set, the song moves on with the clock from here.
    var anchorNanos: Int64?
    var playing = false
    var released = false
    let allowed: @MainActor () -> Bool

    init(hasPcm: Bool, allowed: @escaping @MainActor () -> Bool) {
        self.hasPcm = hasPcm
        self.allowed = allowed
    }

    func playFrom(_ songUs: Int64) -> Bool {
        precondition(!released, "player released")
        guard allowed() else { return false }
        self.songUs = songUs
        playing = true
        return true
    }
    func pause() { playing = false }
    func release() {
        playing = false
        released = true
    }
    func songTimeAt(_ nanoTime: Int64) -> Int64 { songUs + (anchorNanos.map { (nanoTime - $0) / 1000 } ?? 0) }
}

@MainActor
final class FakeGameAudio: GameAudio {
    let hasMusic: Bool
    let options: PlayOptions
    let hitSoundFile: URL?
    let envelope: GainEnvelope
    var outputDevice: OutputDevice?
    var allowed = true
    var songUs: Int64 = 0
    var playing = false
    var released = false
    var hits: [Float] = []
    private let onInterrupted: InterruptionHandler

    init(
        hasMusic: Bool, envelope: GainEnvelope, options: PlayOptions, hitSoundFile: URL?,
        outputDevice: OutputDevice?, onInterrupted: @escaping InterruptionHandler
    ) {
        self.hasMusic = hasMusic
        self.envelope = envelope
        self.options = options
        self.hitSoundFile = hitSoundFile
        self.outputDevice = outputDevice
        self.onInterrupted = onInterrupted
    }

    func interrupt(_ interruption: AudioInterruption) {
        outputDevice = interruption.output
        onInterrupted(interruption)
    }

    func playFrom(_ songUs: Int64) -> Bool {
        precondition(!released, "player released")
        guard allowed else { return false }
        self.songUs = songUs
        playing = true
        return true
    }
    func pause() { playing = false }
    func songTimeAt(_ nanoTime: Int64) -> Int64 { songUs }
    func hit(_ gain: Float) { hits.append(gain) }
    func release() {
        playing = false
        released = true
    }
}

@MainActor
final class FakeCalibrationAudio: CalibrationAudio {
    var device: OutputDevice?
    var isClockLocked = true
    var songMs = 0.0
    var allowed = true
    var released = false
    let interrupt: InterruptionHandler

    init(interrupt: @escaping InterruptionHandler) { self.interrupt = interrupt }

    func start() -> Bool { allowed }
    func songTimeMs(_ nanoTime: Int64) -> Double { Double(nanoTime) / 1_000_000 }
    func release() { released = true }
}

@MainActor
final class FakeAudio: AudioSystem {
    var currentOutput: OutputDevice? = OutputDevice(kind: .speaker, name: "")
    var inCall = false
    var isSilent = false
    var gameAllowed = true
    var musicAllowed = true
    var calibrationAllowed = true
    var players: [FakePlayer] = []
    var games: [FakeGameAudio] = []
    var calibrations: [FakeCalibrationAudio] = []
    var watcher: InterruptionHandler?

    func player(_ pcm: DecodedPcm?) -> any SongPlayer {
        let player = FakePlayer(hasPcm: pcm != nil, allowed: { [unowned self] in musicAllowed })
        players.append(player)
        return player
    }

    func gameAudio(
        _ pcm: DecodedPcm?, envelope: GainEnvelope, options: PlayOptions, hitSoundFile: URL?,
        onInterrupted: @escaping InterruptionHandler
    ) -> any GameAudio {
        let audio = FakeGameAudio(
            hasMusic: pcm != nil, envelope: envelope, options: options, hitSoundFile: hitSoundFile,
            outputDevice: currentOutput, onInterrupted: onInterrupted)
        audio.allowed = gameAllowed
        games.append(audio)
        return audio
    }

    func calibration(onInterrupted: @escaping InterruptionHandler) -> any CalibrationAudio {
        let run = FakeCalibrationAudio(interrupt: onInterrupted)
        run.allowed = calibrationAllowed
        calibrations.append(run)
        return run
    }

    func watchInterruptions(_ handler: @escaping InterruptionHandler) { watcher = handler }
}

@MainActor
final class FakeVibration: HitVibration {
    var hits: [Bool] = []
    func prepare() {}
    func hit(soft: Bool) { hits.append(soft) }
}

final class FakeGenerator: ChartGenerating {
    struct Plan {
        var failure: (any Error)?
        var hold = false
        var chart = DemoChart.build()
    }

    let plan = Locked(Plan())
    let extended = Locked<[TimeSpan]>([])
    let reports = Locked<[GenerationProgress]>([])

    func run(
        _ song: SongInfo, startMs: Int64, endMs: Int64, onProgress: @escaping GenerationProgress
    ) async throws -> Generated {
        reports.withLock { $0.append(onProgress) }
        onProgress(.decode, 1)
        onProgress(.melody, 0.5)
        while plan.withLock({ $0.hold }) { try await Task.sleep(for: .milliseconds(2)) }
        if let error = plan.withLock({ $0.failure }) { throw error }
        let chart = plan.withLock { $0.chart }
        let derived = GameDerived.of(chart, rangeStartMs: startMs, rangeEndMs: endMs)
        return Generated(
            song: PlayableSong(
                title: song.title, artist: song.artist, pcm: nil, chart: chart, rangeStartMs: startMs,
                rangeEndMs: endMs, difficulty: derived.difficulty),
            counts: NoteCounts(tap: derived.tap, hold: derived.hold, line: derived.line), decodeMs: 0, analysisMs: 0,
            modelMs: 0, generateMs: 0, modelProblems: [])
    }

    func extend(
        _ chart: Chart, songUri: String, missing: [TimeSpan], newStartMs: Int64, newEndMs: Int64,
        onProgress: @escaping @Sendable (Int, Int, Float) -> Void
    ) async throws -> Chart {
        extended.withLock { $0 = missing }
        onProgress(0, missing.count, 0.5)
        if let error = plan.withLock({ $0.failure }) { throw error }
        return chart
    }
}

final class FakeLibrary: SongLibrary {
    struct State {
        var access = LibraryAccess.notDetermined
        var answer = LibraryAccess.authorized
        var songs: [DeviceSong] = []
        var files: [UInt64: URL] = [:]
    }

    let state = Locked(State())

    var access: LibraryAccess { state.withLock { $0.access } }
    func requestAccess() async -> LibraryAccess {
        state.withLock {
            $0.access = $0.answer
            return $0.access
        }
    }
    func songs() -> [DeviceSong] { state.withLock { $0.songs } }
    func song(_ persistentId: UInt64) -> DeviceSong? { songs().first { $0.uri == "ipod-library:\(persistentId)" } }
    func assetURL(_ persistentId: UInt64) -> URL? { state.withLock { $0.access == .authorized ? $0.files[persistentId] : nil } }
    func cover(_ persistentId: UInt64, maxEdge: Int) -> CGImage? { nil }
}

@MainActor
final class CountingBackground: BackgroundRunning {
    var open: Set<Int> = []
    var begun = 0

    func begin(_ name: String) -> Int {
        begun += 1
        open.insert(begun)
        return begun
    }
    func end(_ token: Int) { open.remove(token) }
}
