import AVFoundation
import RubatoCore

public struct AudioFocusException: Error, CustomStringConvertible {
    public enum Reason: Sendable {
        case inUseByCall
        case unavailable
    }

    public let reason: Reason
    public let underlying: (any Error)?

    public init(_ reason: Reason, underlying: (any Error)? = nil) {
        self.reason = reason
        self.underlying = underlying
    }

    public var description: String { "audio session not available: \(reason) \(underlying.map { "\($0)" } ?? "")" }
}

enum AudioSessionEvent: Sendable {
    case interruptionBegan
    case routeDisconnected
    case routeChanged
    case mediaServicesReset
}

@MainActor
protocol AudioSessionControlling: AnyObject {
    var currentOutput: OutputDevice? { get }
    func activate(_ owner: ObjectIdentifier) throws
    func deactivate(_ owner: ObjectIdentifier)
    func observe(_ handler: @escaping @MainActor (AudioSessionEvent) -> Void) -> [any NSObjectProtocol]
}

extension AudioSessionControlling {
    func removeObservers(_ observers: [any NSObjectProtocol]) { observers.forEach(NotificationCenter.default.removeObserver) }
}

#if os(iOS)
enum DeviceAudio {
    static let ioBufferDuration = 256.0 / 48_000

    static var outputLatency: Double { AVAudioSession.sharedInstance().outputLatency }

    static var sampleRate: Int {
        let rate = Int(AVAudioSession.sharedInstance().sampleRate)
        return rate > 0 ? rate : 48_000
    }

    static func configureSession() {
        let session = AVAudioSession.sharedInstance()
        if session.category != .playback || session.mode != .default {
            try? session.setCategory(.playback, mode: .default)
        }
        if session.preferredIOBufferDuration != ioBufferDuration {
            try? session.setPreferredIOBufferDuration(ioBufferDuration)
        }
    }
}

@MainActor
final class SystemAudioSession: AudioSessionControlling {
    static let shared = SystemAudioSession()

    private var owners: Set<ObjectIdentifier> = []

    private init() {
        DeviceAudio.configureSession()
    }

    var currentOutput: OutputDevice? {
        AVAudioSession.sharedInstance().currentRoute.outputs.lazy
            .compactMap { outputDevice(port: $0.portType, name: $0.portName) }.first
    }

    func activate(_ owner: ObjectIdentifier) throws {
        DeviceAudio.configureSession()
        do {
            try AVAudioSession.sharedInstance().setActive(true)
            owners.insert(owner)
        } catch {
            let code = AVAudioSession.ErrorCode(rawValue: (error as NSError).code)
            let busy = code == .cannotInterruptOthers || code == .insufficientPriority
            throw AudioFocusException(busy ? .inUseByCall : .unavailable, underlying: error)
        }
    }

    func deactivate(_ owner: ObjectIdentifier) {
        guard owners.remove(owner) != nil, owners.isEmpty else { return }
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    func observe(_ handler: @escaping @MainActor (AudioSessionEvent) -> Void) -> [any NSObjectProtocol] {
        let center = NotificationCenter.default
        let interruption = center.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: nil) { note in
            let type = (note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt).flatMap(AVAudioSession.InterruptionType.init)
            guard type == .began else { return }
            var event = AudioSessionEvent.interruptionBegan
            if #available(iOS 17, *), note.userInfo?[AVAudioSessionInterruptionReasonKey] as? UInt == AVAudioSession.InterruptionReason.routeDisconnected.rawValue {
                event = .routeDisconnected
            }
            DispatchQueue.main.async { MainActor.assumeIsolated { handler(event) } }
        }
        let route = AudioEngineHost.observe(AVAudioSession.routeChangeNotification, nil) { handler(.routeChanged) }
        let reset = AudioEngineHost.observe(AVAudioSession.mediaServicesWereResetNotification, nil) { handler(.mediaServicesReset) }
        return [interruption, route, reset]
    }
}
#else
enum DeviceAudio {
    private static let probe = AVAudioEngine()
    static let outputLatency = probe.outputNode.presentationLatency
    static let sampleRate = Int(probe.outputNode.outputFormat(forBus: 0).sampleRate)

    static func configureSession() {}
}

@MainActor
final class SystemAudioSession: AudioSessionControlling {
    static let shared = SystemAudioSession()

    let currentOutput: OutputDevice? = OutputDevice(kind: .speaker, name: "")

    func activate(_ owner: ObjectIdentifier) throws {}

    func deactivate(_ owner: ObjectIdentifier) {}

    func observe(_ handler: @escaping @MainActor (AudioSessionEvent) -> Void) -> [any NSObjectProtocol] { [] }
}
#endif
