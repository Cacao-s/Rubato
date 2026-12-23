import AVFoundation
import RubatoCore

@MainActor
final class AudioEngineHost {
    enum Output {
        case device
        case manual(ManualOutput)
    }

    enum User { case music, hits }

    enum StopCause { case configurationChange, mediaServicesReset }

    struct Chain: Sendable {
        var speed: Double
        var latency: Double
        var outputRate: Double
    }

    private static let resamplerFrames = 16.0
    private static let stretchLeadFrames = 512.0

    let nanoClock: @Sendable () -> Int64
    let outputLatency: @Sendable () -> Double
    var onStopped: ((StopCause) -> Void)?

    private let output: Output
    private let cycle = RenderCycle()
    private let chainState = Locked(Chain(speed: 1, latency: 0, outputRate: 48_000))
    private(set) var engine: AVAudioEngine?
    private var observers: [any NSObjectProtocol] = []
    private var music: MusicRenderer?
    private var hits: HitRenderer?
    private var speed: Float = 1
    private var users: Set<User> = []

    init(output: Output = .device) {
        self.output = output
        switch output {
        case .device:
            nanoClock = { HostClock.nanoTime() }
            outputLatency = { DeviceAudio.outputLatency }
        case .manual(let manual):
            nanoClock = { manual.nanoTime }
            outputLatency = { manual.latency }
        }
    }

    var isRunning: Bool { engine?.isRunning == true }

    nonisolated func chain() -> Chain { chainState.withLock { $0 } }

    var outputSampleRate: Int {
        switch output {
        case .device: DeviceAudio.sampleRate
        case .manual(let manual): Int(manual.sampleRate)
        }
    }

    func setMusic(_ renderer: MusicRenderer) {
        music = renderer
        tearDown()
    }

    func setHits(_ renderer: HitRenderer) {
        hits = renderer
        tearDown()
    }

    func prepare() {
        engine = try? preparedEngine()
    }

    func start(_ user: User, speed: Float? = nil) throws {
        if let speed, speed != self.speed {
            self.speed = speed
            tearDown()
        }
        users.insert(user)
        if isRunning { return }
        do {
            try startEngine()
        } catch {
            tearDown()
            do {
                try startEngine()
            } catch {
                users.remove(user)
                tearDown()
                throw error
            }
        }
    }

    func stop(_ user: User) {
        users.remove(user)
        if users.isEmpty { engine?.stop() }
    }

    func tearDown() {
        observers.forEach(NotificationCenter.default.removeObserver)
        observers = []
        engine?.stop()
        engine = nil
    }

    func render(_ frameCount: Int) -> [[Float]] {
        guard case .manual(let manual) = output, let engine else { return [] }
        let buffer = AVAudioPCMBuffer(pcmFormat: engine.manualRenderingFormat, frameCapacity: AVAudioFrameCount(frameCount))!
        buffer.frameLength = AVAudioFrameCount(frameCount)
        var status: OSStatus = noErr
        let result = engine.manualRenderingBlock(AVAudioFrameCount(frameCount), buffer.mutableAudioBufferList, &status)
        precondition(result == .success, "manual rendering failed: \(status)")
        manual.advance(frameCount)
        return (0..<2).map { Array(UnsafeBufferPointer(start: buffer.floatChannelData![$0], count: frameCount)) }
    }

    private func startEngine() throws {
        music?.resetChain()
        let engine = try preparedEngine()
        self.engine = engine
        try engine.start()
    }

    private func preparedEngine() throws -> AVAudioEngine {
        if case .device = output { DeviceAudio.configureSession() }
        if let engine {
            let built = engine.mainMixerNode.outputFormat(forBus: 0).sampleRate
            if engine.isInManualRenderingMode
                || (built == engine.outputNode.outputFormat(forBus: 0).sampleRate && Int(built) == DeviceAudio.sampleRate)
            {
                return engine
            }
            tearDown()
        }
        return try build()
    }

    private func build() throws -> AVAudioEngine {
        let engine = AVAudioEngine()
        let outputRate = manual?.sampleRate ?? engine.outputNode.outputFormat(forBus: 0).sampleRate
        guard outputRate > 0, let outputFormat = AVAudioFormat(standardFormatWithSampleRate: outputRate, channels: 2) else {
            throw AudioOutputUnavailable()
        }
        if manual != nil {
            try engine.enableManualRenderingMode(.realtime, format: outputFormat, maximumFrameCount: AVAudioFrameCount(MusicRenderer.maxFrames))
        }
        let mixer = engine.mainMixerNode
        engine.connect(mixer, to: engine.outputNode, format: outputFormat)

        var stretch: AVAudioUnitTimePitch?
        if let music {
            let source = Self.sourceNode(music, cycle)
            let format = AVAudioFormat(standardFormatWithSampleRate: Double(music.sampleRate), channels: 2)!
            engine.attach(source)
            if speed == 1 {
                engine.connect(source, to: mixer, format: format)
            } else {
                let resampler = AVAudioMixerNode()
                let pitch = AVAudioUnitTimePitch()
                pitch.rate = speed
                engine.attach(resampler)
                engine.attach(pitch)
                engine.connect(source, to: resampler, format: format)
                engine.connect(resampler, to: pitch, format: outputFormat)
                engine.connect(pitch, to: mixer, format: outputFormat)
                stretch = pitch
            }
        }
        if let hits {
            let source = Self.sourceNode(hits)
            engine.attach(source)
            engine.connect(source, to: mixer, format: AVAudioFormat(standardFormatWithSampleRate: Double(hits.sampleRate), channels: 2)!)
        }
        Self.observeCycles(of: mixer, manual: manual, cycle)
        observeStops(of: engine)
        engine.prepare()
        let chain = Chain(
            speed: Double(speed), latency: latency(sourceRate: music?.sampleRate, outputRate: outputRate, stretch),
            outputRate: outputRate)
        chainState.withLock { $0 = chain }
        return engine
    }

    private var manual: ManualOutput? {
        if case .manual(let manual) = output { manual } else { nil }
    }

    private func latency(sourceRate: Int?, outputRate: Double, _ stretch: AVAudioUnitTimePitch?) -> Double {
        guard let sourceRate = sourceRate.map(Double.init) else { return 0 }
        let resampler = sourceRate == outputRate ? 0 : Self.resamplerFrames / sourceRate
        guard let stretch else { return resampler }
        let stretching = 1 / Double(speed) - 1
        return resampler / Double(speed) + stretch.auAudioUnit.latency - Self.stretchLeadFrames / outputRate * stretching
    }

    private nonisolated static func sourceNode(_ renderer: MusicRenderer, _ cycle: RenderCycle) -> AVAudioSourceNode {
        let format = AVAudioFormat(standardFormatWithSampleRate: Double(renderer.sampleRate), channels: 2)!
        return AVAudioSourceNode(format: format) { _, _, frameCount, output in
            renderer.render(Int(frameCount), into: UnsafeMutableAudioBufferListPointer(output), cycle: cycle)
            return noErr
        }
    }

    private nonisolated static func sourceNode(_ renderer: HitRenderer) -> AVAudioSourceNode {
        let format = AVAudioFormat(standardFormatWithSampleRate: Double(renderer.sampleRate), channels: 2)!
        return AVAudioSourceNode(format: format) { _, _, frameCount, output in
            renderer.render(Int(frameCount), into: UnsafeMutableAudioBufferListPointer(output))
            return noErr
        }
    }

    private nonisolated static func observeCycles(of mixer: AVAudioMixerNode, manual: ManualOutput?, _ cycle: RenderCycle) {
        _ = HostClock.nanos(hostTime: 0)
        _ = mixer.auAudioUnit.token(byAddingRenderObserver: { flags, timestamp, _, _ in
            guard flags.contains(.unitRenderAction_PreRender) else { return }
            let time = timestamp.pointee
            cycle.begin(
                sampleTime: time.mSampleTime, hostNanos: manual?.nanoTime ?? HostClock.nanos(hostTime: time.mHostTime))
        })
    }

    private func observeStops(of engine: AVAudioEngine) {
        guard case .device = output else { return }
        observers.append(Self.observe(.AVAudioEngineConfigurationChange, engine) { [weak self] in self?.stopped(.configurationChange) })
        #if os(iOS)
        observers.append(Self.observe(AVAudioSession.mediaServicesWereResetNotification, nil) { [weak self] in self?.stopped(.mediaServicesReset) })
        #endif
    }

    private func stopped(_ cause: StopCause) {
        if cause == .configurationChange && isRunning { return }
        tearDown()
        onStopped?(cause)
    }

    nonisolated static func observe(_ name: Notification.Name, _ object: AnyObject?, _ body: @escaping @MainActor @Sendable () -> Void)
        -> any NSObjectProtocol
    {
        NotificationCenter.default.addObserver(forName: name, object: object, queue: nil) { _ in
            DispatchQueue.main.async { MainActor.assumeIsolated(body) }
        }
    }
}

struct AudioOutputUnavailable: Error {}

final class ManualOutput: Sendable {
    let sampleRate: Double
    let latency: Double
    let clockSkew: Double
    private let epoch: Int64 = 1_000_000_000_000
    private let frames = Locked(0)

    init(sampleRate: Double = 48_000, latency: Double = 0, clockSkew: Double = 1) {
        self.sampleRate = sampleRate
        self.latency = latency
        self.clockSkew = clockSkew
    }

    var nanoTime: Int64 { epoch + Int64(Double(frames.withLock { $0 }) / sampleRate * clockSkew * 1_000_000_000) }

    func advance(_ count: Int) { frames.withLock { $0 += count } }
}
