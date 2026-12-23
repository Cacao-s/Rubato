import CoreText
import Foundation
import RubatoCore
import SwiftUI
import Testing

@testable import RubatoRender

@Suite(.timeLimit(.minutes(1)))
struct AppThemeTests {
    @Test func missingOrUnknownIdFallsBackToTheFirstTheme() {
        #expect(AppTheme.byId(nil) == AppTheme.starTrail)
        #expect(AppTheme.byId("star_trail") == AppTheme.starTrail)
        #expect(AppTheme.byId("theme_2") == AppTheme.firstSnow)
    }

    @Test func idsCarryNoDisplayNameOrBrightness() {
        for theme in AppTheme.all { #expect(theme.id.wholeMatch(of: /theme_[0-9]+/) != nil) }
    }

    @Test func everyFileAThemeNamesShipsWithTheAndroidApp() {
        for theme in AppTheme.all {
            let files = ["res/font/\(theme.fontFile)"] + [theme.backgroundFile, theme.coverFile, theme.hitSoundFile].compactMap { $0.map { "assets/\($0)" } }
            for file in files { #expect(FileManager.default.fileExists(atPath: Assets.main.appending(path: file).path), "\(file)") }
        }
    }

    @Test func starTrailBackgroundIsALossyWebpUnder600KB() throws {
        let bytes = [UInt8](try Data(contentsOf: Assets.main.appending(path: "assets/\(AppTheme.starTrail.backgroundFile!)")))
        #expect(bytes.count <= 600_000)
        #expect(String(decoding: bytes[0..<4], as: UTF8.self) == "RIFF")
        #expect(String(decoding: bytes[8..<16], as: UTF8.self) == "WEBPVP8 ")
        let image = try #require(Assets.background(AppTheme.starTrail))
        #expect((image.width, image.height) == (2560, 1440))
        #expect(AppTheme.firstSnow.backgroundFile == nil)
    }

    @Test(arguments: [(AppTheme.starTrail, "PlayTheme.kt"), (AppTheme.firstSnow, "SnowTheme.kt")])
    func colorsMatchTheAndroidPalette(theme: ThemeColors, file: String) throws {
        let source = try String(contentsOf: Assets.main.appending(path: "java/com/ruru/rubato/play/\(file)"), encoding: .utf8)
        let android = Dictionary(uniqueKeysWithValues: source.matches(of: /const val ([A-Z_]+) = 0x([0-9A-F]{8})/).map { (String($0.1), UInt32($0.2, radix: 16)!) })
        let ios: [String: ThemeColor] = [
            "BG_TOP": theme.bgTop, "BG_BOTTOM": theme.bgBottom, "JUDGE_LINE": theme.judgeLine, "OUTSIDE_SWEEP": theme.outsideSweep,
            "TAP": theme.tap, "HOLD": theme.hold, "LINE": theme.line, "PERFECT": theme.perfect, "GREAT": theme.great,
            "GOOD": theme.good, "MISS": theme.miss, "HUD": theme.hud, "SUBTLE": theme.subtle, "ACCENT": theme.accent,
        ]
        for (name, color) in ios { #expect(android[name] == color.argb, "\(name)") }
    }

    @Test func hudAndGradeTextStayReadableOnTheirBackground() {
        for theme in AppTheme.all {
            for color in [theme.hud, theme.subtle] + Grade.allCases.map(theme.gradeColor) {
                #expect(contrast(color, theme.bgTop) >= 3, "\(theme.id) \(String(color.argb, radix: 16))")
            }
            #expect(contrast(theme.hud, theme.bgTop) >= 4.5)
        }
    }

    private func contrast(_ a: ThemeColor, _ b: ThemeColor) -> Double {
        let values = [a, b].map { color -> Double in
            let channels = [16, 8, 0].map { shift -> Double in
                let v = Double((color.argb >> UInt32(shift)) & 0xFF) / 255
                return v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2]
        }.sorted()
        return (values[1] + 0.05) / (values[0] + 0.05)
    }
}

/// Reference numbers were produced with fontTools (`instancer.instantiateVariableFont(font, {"wght": w})`, 1000 units per em).
@Suite(.timeLimit(.minutes(1)))
struct ThemeFontTests {
    struct Shape: Sendable {
        let theme: ThemeColors
        let weight: Double
        let glyph: Character
        let advance: Double
        let bounds: [Double]
    }

    static let shapes = [
        Shape(theme: AppTheme.starTrail, weight: 600, glyph: "0", advance: 660, bounds: [36.25, -10.5, 624, 713.5]),
        Shape(theme: AppTheme.starTrail, weight: 600, glyph: "P", advance: 616, bounds: [71.75, 0, 584.5, 703]),
        Shape(theme: AppTheme.starTrail, weight: 600, glyph: "8", advance: 555, bounds: [33, -10.5, 522, 714.25]),
        Shape(theme: AppTheme.starTrail, weight: 100, glyph: "0", advance: 659, bounds: [65, -10, 594, 686]),
        Shape(theme: AppTheme.firstSnow, weight: 600, glyph: "0", advance: 625, bounds: [35.3, -2.2, 590, 667.4]),
        Shape(theme: AppTheme.firstSnow, weight: 600, glyph: "P", advance: 611, bounds: [100.4, 0, 569.8, 728.2]),
        Shape(theme: AppTheme.firstSnow, weight: 600, glyph: "8", advance: 527, bounds: [22.8, -8, 503.8, 668]),
        Shape(theme: AppTheme.firstSnow, weight: 100, glyph: "P", advance: 530, bounds: [119, 0, 466, 702]),
    ]

    @Test(arguments: shapes)
    func variableWeightReachesTheGlyphs(shape: Shape) throws {
        let url = Assets.main.appending(path: "res/font/\(shape.theme.fontFile)")
        let font = try #require(ThemeFont(url: url, weight: shape.weight)).ctFont(size: 1000)
        var characters = Array(String(shape.glyph).utf16)
        var glyphs = [CGGlyph](repeating: 0, count: 1)
        #expect(CTFontGetGlyphsForCharacters(font, &characters, &glyphs, 1))
        #expect(abs(CTFontGetAdvancesForGlyphs(font, .horizontal, glyphs, nil, 1) - shape.advance) <= 1)
        let box = try #require(CTFontCreatePathForGlyph(font, glyphs[0], nil)).boundingBoxOfPath
        for (actual, expected) in zip([box.minX, box.minY, box.maxX, box.maxY], shape.bounds) {
            #expect(abs(actual - expected) <= 1.5, "\(box)")
        }
    }

    @Test(arguments: AppTheme.all)
    func defaultWeightIsTheAndroidOne(theme: ThemeColors) throws {
        let font = try #require(Assets.font(theme)).ctFont(size: 20)
        let axes = try #require(CTFontCopyVariation(font) as? [Int: Double])
        #expect(axes[0x7767_6874] == 600)
        #expect(AppTheme.fontWeight == 600)
    }

    @MainActor
    @Test(arguments: AppTheme.all)
    func swiftUITextKeepsTheWeight(theme: ThemeColors) throws {
        func ink(weight: Double) throws -> Double {
            let url = Assets.main.appending(path: "res/font/\(theme.fontFile)")
            let font = try #require(ThemeFont(url: url, weight: weight))
            let text = Text(verbatim: "PERFECT 0225000").font(font.font(size: 60)).foregroundStyle(.black).padding(10).background(.white)
            let renderer = ImageRenderer(content: text)
            let pixels = Pixels(try #require(renderer.cgImage))
            var sum = 0.0
            for y in 0..<pixels.image.height { for x in 0..<pixels.image.width { sum += 255 - pixels.luminance(x, y) } }
            return sum
        }
        #expect(try ink(weight: 600) > 1.8 * ink(weight: 100))
    }
}
