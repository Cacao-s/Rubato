import CoreText
import RubatoCore
import SwiftUI

final class HudText {
    private static let comboSize = 0.06
    private static let captionSize = 0.024
    private static let scoreSize = 0.062
    private static let gradeSize = 0.046
    private static let countdownSize = 0.22
    private static let scoreDigits = 7

    let gradeHeight: CGFloat
    let countdownHeight: CGFloat
    let comboCaption: Sprite

    private let theme: ThemeColors
    private let scale: CGFloat
    private let grades: [Grade: Sprite]
    private let countdowns: [Sprite]
    private let comboFont: CTFont
    private let digits: [Sprite]
    private let digitCell: CGFloat
    private var lastCombo: (value: Int, sprite: Sprite)?
    private var lastScore: (value: Int64, digits: [Int]) = (0, Array(repeating: 0, count: scoreDigits))

    init(layout: PlayLayout, theme: ThemeColors, font: ThemeFont?, scale: CGFloat) {
        func face(_ ratio: Double) -> CTFont {
            let size = layout.length(ratio)
            return font?.ctFont(size: size) ?? ThemeFont.system(size: size)
        }
        self.theme = theme
        self.scale = scale
        gradeHeight = layout.length(Self.gradeSize)
        countdownHeight = layout.length(Self.countdownSize)
        let gradeFont = face(Self.gradeSize)
        grades = Dictionary(uniqueKeysWithValues: Grade.allCases.map {
            ($0, .outlined(
                AppTheme.gradeText($0), font: gradeFont, outlineRatio: Sprite.stringOutline, bold: $0 != .miss, color: theme.gradeColor($0),
                outlineColor: theme.bgTop, scale: scale))
        })
        let countdownFont = face(Self.countdownSize)
        countdowns = (1...ResumeRule.countdownBeats).map {
            .outlined(
                String($0), font: countdownFont, outlineRatio: Sprite.digitOutline, color: theme.hud, outlineColor: theme.bgTop, scale: scale)
        }
        comboCaption = .outlined(
            "COMBO", font: face(Self.captionSize), outlineRatio: Sprite.stringOutline, color: theme.subtle, outlineColor: theme.bgTop, scale: scale)
        comboFont = face(Self.comboSize)
        let scoreFont = face(Self.scoreSize)
        let shapes = (0...9).map { ShapedText(String($0), font: scoreFont) }
        digitCell = shapes[0].width * 1.08
        digits = shapes.map { .plain($0, color: theme.hud, x: -$0.width / 2, scale: scale) }
    }

    func grade(_ grade: Grade) -> Sprite { grades[grade]! }

    func countdown(_ n: Int) -> Sprite { countdowns[n - 1] }

    func combo(_ value: Int) -> Sprite {
        if let lastCombo, lastCombo.value == value { return lastCombo.sprite }
        let sprite = Sprite.outlined(
            String(value), font: comboFont, outlineRatio: Sprite.digitOutline, color: theme.hud, outlineColor: theme.bgTop, scale: scale)
        lastCombo = (value, sprite)
        return sprite
    }

    func drawScore(_ context: inout GraphicsContext, _ value: Int64, right: CGFloat, baseline: CGFloat) {
        if lastScore.value != value {
            let shown = String(max(value, 0)).compactMap(\.wholeNumberValue)
            lastScore = (value, Array(repeating: 0, count: max(0, Self.scoreDigits - shown.count)) + shown)
        }
        for (index, digit) in lastScore.digits.enumerated() {
            let center = right - (CGFloat(lastScore.digits.count - index) - 0.5) * digitCell
            context.draw(digits[digit], at: CGPoint(x: center, y: baseline), still: true)
        }
    }
}
