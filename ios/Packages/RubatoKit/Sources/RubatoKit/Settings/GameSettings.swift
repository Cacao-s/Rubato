/// Settings stored in the database, so they travel with a backup.
public struct GameSettings: Equatable, Sendable {
    public var language: AppLanguage
    public var themeId: String?
    public var hitSound: Bool
    public var hitSoundBluetooth: Bool
    public var uiSound: Bool

    public init(
        language: AppLanguage = .system, themeId: String? = nil, hitSound: Bool = true, hitSoundBluetooth: Bool = false,
        uiSound: Bool = true
    ) {
        self.language = language
        self.themeId = themeId
        self.hitSound = hitSound
        self.hitSoundBluetooth = hitSoundBluetooth
        self.uiSound = uiSound
    }
}

public protocol GameSettingsStore: Sendable {
    func load() -> GameSettings
    func save(_ settings: GameSettings) throws
}

public enum RefreshChoice: String, CaseIterable, Sendable {
    case max
    case saver

    public var code: String { rawValue }

    public static func fromCode(_ code: String?) -> RefreshChoice { code.flatMap(RefreshChoice.init(rawValue:)) ?? .max }
}
