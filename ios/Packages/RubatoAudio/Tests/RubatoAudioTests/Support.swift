import Foundation
import RubatoCore

@testable import RubatoAudio

let msNanos: Int64 = 1_000_000

enum Files {
    static let fixtures = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("Fixtures")
    static let androidAssets = fixtures.appendingPathComponent("../../../../../../android/app/src/main/assets").standardizedFileURL

    static func fixture(_ name: String) -> AudioSource { .filePath(fixtures.appendingPathComponent(name).path) }
    static let demoSong = AudioSource.filePath(androidAssets.appendingPathComponent("demo/demo-song.mp3").path)
    static let themeHit = AudioSource.filePath(androidAssets.appendingPathComponent("themes/theme_2/hit.wav").path)
}

func temporaryFile(_ name: String, _ data: Data) throws -> URL {
    let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    let url = folder.appendingPathComponent(name)
    try data.write(to: url)
    return url
}

enum Pulse {
    static let halfWidth = 24

    static func value(_ distance: Int, sampleRate: Int) -> Double {
        guard abs(distance) <= halfWidth else { return 0 }
        let k = Double(distance)
        return 0.5 * (1 + cos(.pi * k / Double(halfWidth + 1))) * cos(2 * .pi * k * 2500 / Double(sampleRate))
    }

    static func samples(sampleRate: Int, seconds: Double, at times: [Double], channels: Int = 2) -> [Int16] {
        var out = [Int16](repeating: 0, count: Int(seconds * Double(sampleRate)) * channels)
        for time in times {
            let center = Int((time * Double(sampleRate)).rounded())
            for k in -halfWidth...halfWidth where (center + k) * channels >= 0 && (center + k) * channels < out.count {
                for c in 0..<channels { out[(center + k) * channels + c] = Int16(26_000 * value(k, sampleRate: sampleRate)) }
            }
        }
        return out
    }

    static func centers(_ samples: [Float], threshold: Float = 0.05, gap: Int = 6_000) -> [Double] {
        var centers: [Double] = []
        var weight = 0.0
        var moment = 0.0
        var last = -1
        for (i, value) in samples.enumerated() where abs(value) > threshold {
            if last >= 0 && i - last > gap {
                centers.append(moment / weight)
                weight = 0
                moment = 0
            }
            let power = Double(value * value)
            weight += power
            moment += power * Double(i)
            last = i
        }
        if weight > 0 { centers.append(moment / weight) }
        return centers
    }
}

func wavData(_ samples: [Int16], sampleRate: Int, channels: Int) -> Data {
    var data = Data()
    func append<T: FixedWidthInteger>(_ value: T) { withUnsafeBytes(of: value.littleEndian) { data.append(contentsOf: $0) } }
    data.append(contentsOf: "RIFF".utf8)
    append(UInt32(36 + samples.count * 2))
    data.append(contentsOf: "WAVEfmt ".utf8)
    append(UInt32(16))
    append(UInt16(1))
    append(UInt16(channels))
    append(UInt32(sampleRate))
    append(UInt32(sampleRate * channels * 2))
    append(UInt16(channels * 2))
    append(UInt16(16))
    data.append(contentsOf: "data".utf8)
    append(UInt32(samples.count * 2))
    samples.forEach(append)
    return data
}

@MainActor
final class OfflineOutput {
    static let block = 256

    let manual: ManualOutput
    let host: AudioEngineHost
    let epoch: Int64
    private(set) var left: [Float] = []
    private(set) var right: [Float] = []
    var onFrame: ((Int64) -> Void)?

    init(sampleRate: Double = 48_000, latency: Double = 0, clockSkew: Double = 1) {
        manual = ManualOutput(sampleRate: sampleRate, latency: latency, clockSkew: clockSkew)
        host = AudioEngineHost(output: .manual(manual))
        epoch = manual.nanoTime
    }

    var now: Int64 { manual.nanoTime }
    var renderedUs: Int64 { Int64(Double(left.count) / manual.sampleRate * 1_000_000) }

    func run(_ seconds: Double, block: Int = block, each: () -> Void = {}) {
        let end = left.count + Int(seconds * manual.sampleRate)
        while left.count < end {
            let channels = host.render(block)
            left += channels[0]
            right += channels[1]
            onFrame?(now)
            each()
        }
    }

    func heardAt(_ sample: Double) -> Int64 {
        epoch + Int64((sample / manual.sampleRate * manual.clockSkew + manual.latency) * 1_000_000_000)
    }
}

final class FakeNanoClock: @unchecked Sendable {
    var now: Int64
    init(_ now: Int64) { self.now = now }
}

@MainActor
final class FakeAudioSession: AudioSessionControlling {
    var currentOutput: OutputDevice? = OutputDevice(kind: .wired, name: "")
    var refusal: AudioFocusException?
    private(set) var active: Set<ObjectIdentifier> = []
    private var handler: (@MainActor (AudioSessionEvent) -> Void)?

    func activate(_ owner: ObjectIdentifier) throws {
        if let refusal { throw refusal }
        active.insert(owner)
    }

    func deactivate(_ owner: ObjectIdentifier) { active.remove(owner) }

    func observe(_ handler: @escaping @MainActor (AudioSessionEvent) -> Void) -> [any NSObjectProtocol] {
        self.handler = handler
        return []
    }

    func send(_ event: AudioSessionEvent) { handler?(event) }
}
