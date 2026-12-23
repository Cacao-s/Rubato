public enum OutputKind: String, CaseIterable, Sendable {
    case bluetooth
    case wired
    case usb
    case speaker
    case other

    public var code: String { rawValue }

    public var priority: Int {
        switch self {
        case .bluetooth: 4
        case .wired: 3
        case .usb: 2
        case .speaker: 1
        case .other: 0
        }
    }
}

public struct OutputDevice: Hashable, Sendable {
    public var kind: OutputKind
    public var name: String

    public init(kind: OutputKind, name: String) {
        self.kind = kind
        self.name = name
    }

    public var calibrationKey: String { "\(kind.code):\(name)" }
}

public func likelyActiveOutput<C: Collection>(_ devices: C) -> OutputDevice? where C.Element == OutputDevice {
    var best: OutputDevice?
    for device in devices where best == nil || device.kind.priority > best!.kind.priority { best = device }
    return best
}

public func hitSoundAudible(enabled: Bool, playOnBluetooth: Bool, output: OutputKind?) -> Bool {
    enabled && (output != .bluetooth || playOnBluetooth)
}
