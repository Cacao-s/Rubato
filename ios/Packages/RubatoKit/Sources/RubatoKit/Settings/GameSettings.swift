import RubatoCore

/// The player's own picture behind the notes. `dim` and `blur` are percentages.
public struct BackgroundSettings: Equatable, Sendable {
    public static let defaultDim = 60
    public static let defaultBlur = 20

    public var on: Bool
    public var dim: Int
    public var blur: Int

    public init(on: Bool = false, dim: Int = defaultDim, blur: Int = defaultBlur) {
        self.on = on
        self.dim = dim
        self.blur = blur
    }
}

/// Settings stored in the database, so they travel with a backup.
public struct GameSettings: Equatable, Sendable {
    public var language: AppLanguage
    public var themeId: String?
    public var hitSound: Bool
    public var hitSoundBluetooth: Bool
    public var uiSound: Bool
    public var speed: PlaySpeed
    public var haptic: Bool
    public var background: BackgroundSettings

    public init(
        language: AppLanguage = .system, themeId: String? = nil, hitSound: Bool = true, hitSoundBluetooth: Bool = false,
        uiSound: Bool = true, speed: PlaySpeed = .normal, haptic: Bool = true,
        background: BackgroundSettings = BackgroundSettings()
    ) {
        self.language = language
        self.themeId = themeId
        self.hitSound = hitSound
        self.hitSoundBluetooth = hitSoundBluetooth
        self.uiSound = uiSound
        self.speed = speed
        self.haptic = haptic
        self.background = background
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
