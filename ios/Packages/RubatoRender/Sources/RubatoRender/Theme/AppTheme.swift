import RubatoCore
import SwiftUI

public enum ThemeArt: Sendable {
    case starTrail
    case firstSnow
}

public struct ThemeColors: Identifiable, Equatable, Sendable {
    public let id: String
    public let art: ThemeArt
    public let bright: Bool
    public let bgTop: ThemeColor
    public let bgBottom: ThemeColor
    public let judgeLine: ThemeColor
    public let outsideSweep: ThemeColor
    public let tap: ThemeColor
    public let hold: ThemeColor
    public let line: ThemeColor
    public let perfect: ThemeColor
    public let great: ThemeColor
    public let good: ThemeColor
    public let miss: ThemeColor
    public let hud: ThemeColor
    public let subtle: ThemeColor
    public let accent: ThemeColor
    public let onAccent: ThemeColor
    public let fontFile: String
    public let backgroundFile: String?
    public let coverFile: String
    public let hitSoundFile: String?

    public var colorScheme: ColorScheme { bright ? .light : .dark }

    public func gradeColor(_ grade: Grade) -> ThemeColor {
        switch grade {
        case .perfect: perfect
        case .great: great
        case .good: good
        case .miss: miss
        }
    }

    public func noteColor(_ kind: NoteKind) -> ThemeColor {
        switch kind {
        case .tap: tap
        case .hold: hold
        case .line: line
        }
    }
}

public enum AppTheme {
    public static let nextPassAlpha = 0.35
    public static let fontWeight = 600.0

    public static let starTrail = ThemeColors(
        id: "theme_1", art: .starTrail, bright: false,
        bgTop: StarTrailTheme.bgTop, bgBottom: StarTrailTheme.bgBottom, judgeLine: StarTrailTheme.judgeLine,
        outsideSweep: StarTrailTheme.outsideSweep,
        tap: StarTrailTheme.tap, hold: StarTrailTheme.hold, line: StarTrailTheme.line,
        perfect: StarTrailTheme.perfect, great: StarTrailTheme.great, good: StarTrailTheme.good, miss: StarTrailTheme.miss,
        hud: StarTrailTheme.hud, subtle: StarTrailTheme.subtle, accent: StarTrailTheme.accent, onAccent: StarTrailTheme.bgTop,
        fontFile: "outfit.ttf",
        backgroundFile: "themes/theme_1/background.webp", coverFile: "themes/theme_1/cover.webp", hitSoundFile: nil)

    public static let firstSnow = ThemeColors(
        id: "theme_2", art: .firstSnow, bright: true,
        bgTop: FirstSnowTheme.bgTop, bgBottom: FirstSnowTheme.bgBottom, judgeLine: FirstSnowTheme.judgeLine,
        outsideSweep: FirstSnowTheme.outsideSweep,
        tap: FirstSnowTheme.tap, hold: FirstSnowTheme.hold, line: FirstSnowTheme.line,
        perfect: FirstSnowTheme.perfect, great: FirstSnowTheme.great, good: FirstSnowTheme.good, miss: FirstSnowTheme.miss,
        hud: FirstSnowTheme.hud, subtle: FirstSnowTheme.subtle, accent: FirstSnowTheme.accent, onAccent: FirstSnowTheme.onAccent,
        fontFile: "josefin_sans.ttf",
        backgroundFile: nil, coverFile: "themes/theme_2/cover.webp", hitSoundFile: "themes/theme_2/hit.wav")

    public static let all = [starTrail, firstSnow]

    public static func byId(_ id: String?) -> ThemeColors {
        all.first { $0.id == id } ?? starTrail
    }

    public static func gradeText(_ grade: Grade) -> String {
        switch grade {
        case .perfect: "Perfect"
        case .great: "Great"
        case .good: "Good"
        case .miss: "Miss"
        }
    }
}

extension EnvironmentValues {
    @Entry public var appTheme: ThemeColors = AppTheme.starTrail
}
