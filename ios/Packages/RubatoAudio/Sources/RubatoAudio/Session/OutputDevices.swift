import RubatoCore

#if os(iOS)
import AVFoundation

public func outputKindOf(_ port: AVAudioSession.Port) -> OutputKind? {
    switch port {
    case .builtInSpeaker: .speaker
    case .headphones, .lineOut: .wired
    case .bluetoothA2DP, .bluetoothHFP, .bluetoothLE: .bluetooth
    case .usbAudio: .usb
    case .builtInReceiver, .builtInMic, .headsetMic, .lineIn: nil
    default: .other
    }
}

public func outputDevice(port: AVAudioSession.Port, name: String) -> OutputDevice? {
    outputKindOf(port).map { kind in
        OutputDevice(kind: kind, name: kind == .speaker || kind == .wired ? "" : name)
    }
}
#endif

@MainActor
public final class OutputDeviceTracker {
    private let session: any AudioSessionControlling

    public convenience init() { self.init(session: SystemAudioSession.shared) }

    init(session: any AudioSessionControlling) { self.session = session }

    public func current() -> OutputDevice? { session.currentOutput }
}
