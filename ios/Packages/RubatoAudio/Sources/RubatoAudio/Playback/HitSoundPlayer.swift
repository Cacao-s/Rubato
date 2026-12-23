import AVFoundation
import RubatoCore

@MainActor
public final class HitSoundPlayer {
    private static let maxSoundSeconds = 2.0

    public let sampleRate: Int
    public var enabled = true
    public var playOnBluetooth = false
    public var output: OutputKind?

    public var sound: HitSound {
        didSet {
            precondition(sound.sampleRate == sampleRate, "hit sound must be \(sampleRate) Hz, was \(sound.sampleRate)")
            loaded.append(sound)
        }
    }

    private let host: AudioEngineHost
    private let renderer: HitRenderer
    private var loaded: [HitSound] = []
    private var running = false

    public convenience init() {
        self.init(host: AudioEngineHost())
        host.onStopped = { [weak self] _ in
            guard let self, self.running else { return }
            self.start()
        }
    }

    init(host: AudioEngineHost) {
        self.host = host
        sampleRate = host.outputSampleRate
        sound = HitSound.click(sampleRate: sampleRate)
        renderer = HitRenderer(sampleRate: sampleRate)
        loaded = [sound]
        host.setHits(renderer)
    }

    public var isAudible: Bool { hitSoundAudible(enabled: enabled, playOnBluetooth: playOnBluetooth, output: output) }

    public func loadSound(_ source: AudioSource) throws {
        let url = try source.resolve()
        do {
            let file = try AVAudioFile(forReading: url, commonFormat: .pcmFormatInt16, interleaved: true)
            let format = file.processingFormat
            let limit = AVAudioFramePosition(format.sampleRate * Self.maxSoundSeconds)
            guard let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: AVAudioFrameCount(min(file.length, limit))),
                buffer.frameCapacity > 0
            else { throw AudioDecodeException("empty sound: \(url.lastPathComponent)") }
            try file.read(into: buffer, frameCount: buffer.frameCapacity)
            let channelCount = Int(format.channelCount)
            let samples = UnsafeBufferPointer(start: buffer.int16ChannelData![0], count: Int(buffer.frameLength) * channelCount)
            sound = HitSound.fromPcm16(
                Array(samples), channelCount: channelCount, fromRate: Int(format.sampleRate), toRate: sampleRate)
        } catch let error as AudioDecodeException {
            throw error
        } catch {
            throw AudioDecodeException("cannot read sound: \(url.lastPathComponent)", underlying: error)
        }
    }

    public func hit(gain: Float = 1) {
        if running && isAudible { renderer.mixer.trigger(sound, gain: gain) }
    }

    public func start() {
        running = (try? host.start(.hits)) != nil
    }

    public func stop() {
        running = false
        host.stop(.hits)
        if !host.isRunning { renderer.mixer.clear() }
    }

    public func release() {
        stop()
        host.tearDown()
    }
}
