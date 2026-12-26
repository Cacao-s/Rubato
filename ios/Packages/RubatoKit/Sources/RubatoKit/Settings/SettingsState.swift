import Combine
import RubatoCore
import RubatoRender

public struct ThemeOption: Equatable, Identifiable, Sendable {
    public let id: String
    public let name: StringKey
    public let colors: ThemeColors
}

public enum AppThemes {
    public static let all = [
        ThemeOption(id: AppTheme.starTrail.id, name: .theme_1_name, colors: AppTheme.starTrail),
        ThemeOption(id: AppTheme.firstSnow.id, name: .theme_2_name, colors: AppTheme.firstSnow),
    ]

    public static func byId(_ id: String?) -> ThemeOption { all.first { $0.id == id } ?? all[0] }
}

/// S9, S10, S11: the settings and the measurements of this device.
@MainActor
public final class SettingsState: ObservableObject {
    @Published public private(set) var game: GameSettings
    @Published public private(set) var calibration: CalibrationTable
    @Published public private(set) var touchMax: Int?
    @Published public private(set) var refresh: RefreshChoice
    @Published public private(set) var output: OutputDevice?

    /// Refresh rate of the screen in Hz.
    public let maxRefreshRate: Double

    var onThemeChanged: ((ThemeOption) -> Void)?
    var onSpeedChanged: (() -> Void)?

    private let games: any GameSettingsStore
    private let device: DeviceStore
    private let audio: any AudioSystem
    private let vibration: (any HitVibration)?
    private let localizer: Localizer

    init(
        games: any GameSettingsStore, device: DeviceStore, audio: any AudioSystem, vibration: (any HitVibration)? = nil,
        localizer: Localizer, maxRefreshRate: Double
    ) {
        self.games = games
        self.device = device
        self.audio = audio
        self.vibration = vibration
        self.localizer = localizer
        self.maxRefreshRate = maxRefreshRate
        game = games.load()
        calibration = device.calibration()
        touchMax = device.touchMaxFingers
        refresh = device.refreshChoice
        output = audio.currentOutput
        localizer.setLanguage(game.language)
    }

    public var canVibrate: Bool { vibration != nil }
    public var showsRefreshChoice: Bool { maxRefreshRate > 60.5 }
    public var theme: ThemeOption { AppThemes.byId(game.themeId) }

    func reload() {
        game = games.load()
        localizer.setLanguage(game.language)
        onThemeChanged?(theme)
    }

    public func refreshOutput() { output = audio.currentOutput }

    public func setLanguage(_ language: AppLanguage) {
        if language == game.language { return }
        update { $0.language = language }
        localizer.setLanguage(language)
    }

    public func setTheme(_ id: String) {
        update { $0.themeId = id }
        onThemeChanged?(theme)
    }

    public func setHitSound(_ on: Bool) { update { $0.hitSound = on } }
    public func setHitSoundBluetooth(_ on: Bool) { update { $0.hitSoundBluetooth = on } }
    public func setUiSound(_ on: Bool) { update { $0.uiSound = on } }

    /// Turning it on vibrates once, so the player feels what it is.
    public func setHaptic(_ on: Bool) {
        update { $0.haptic = on }
        if on { vibration?.hit(soft: false) }
    }

    public func setBackground(_ change: (inout BackgroundSettings) -> Void) { update { change(&$0.background) } }

    /// The line speed of every game without a speed of its own.
    public func setSpeed(_ speed: PlaySpeed) {
        update { $0.speed = speed }
        onSpeedChanged?()
    }

    public func chooseRefresh(_ choice: RefreshChoice) {
        device.refreshChoice = choice
        refresh = choice
    }

    public func saveCalibration(_ target: OutputDevice, offsetMs: Int, by: String) {
        calibration = device.saveCalibration(target, offsetMs: offsetMs, by: by)
    }

    public func calibrationEntry(_ target: OutputDevice) -> CalibrationEntry? { calibration.entryFor(target) }

    public func saveTouchMax(_ count: Int) {
        if device.saveTouchMax(count) != nil { touchMax = device.touchMaxFingers }
    }

    public func markTutorialSeen() { device.tutorialSeen = true }

    private func update(_ change: (inout GameSettings) -> Void) {
        change(&game)
        try? games.save(game)
    }
}
