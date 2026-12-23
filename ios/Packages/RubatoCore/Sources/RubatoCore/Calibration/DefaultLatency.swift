public enum DefaultLatency {
    private static let speakerMs = 30
    private static let bluetoothMs = 30
    public static let touchOnlyMs = 0

    public static func forKind(_ kind: OutputKind) -> Int {
        switch kind {
        case .bluetooth: bluetoothMs
        case .speaker, .wired, .usb, .other: speakerMs
        }
    }
}
