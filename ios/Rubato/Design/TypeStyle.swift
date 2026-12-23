import RubatoRender
import SwiftUI

enum TypeStyle {
    case display, large, title, heading, body, secondary, caption

    var size: CGFloat {
        switch self {
        case .display: 40
        case .large: 26
        case .title: 21
        case .heading: 17
        case .body: 16
        case .secondary: 14
        case .caption: 12
        }
    }

    var weight: Font.Weight {
        switch self {
        case .display, .large: .bold
        case .title, .heading: .semibold
        case .body, .secondary, .caption: .regular
        }
    }

    var metrics: UIFontMetrics {
        switch self {
        case .display, .large: UIFontMetrics(forTextStyle: .title1)
        case .title: UIFontMetrics(forTextStyle: .title2)
        case .heading: UIFontMetrics(forTextStyle: .headline)
        case .body: UIFontMetrics(forTextStyle: .body)
        case .secondary: UIFontMetrics(forTextStyle: .subheadline)
        case .caption: UIFontMetrics(forTextStyle: .caption1)
        }
    }
}

@MainActor
enum ThemeFonts {
    private static var loaded: [String: ThemeFont] = [:]

    static func themeFont(_ theme: ThemeColors) -> ThemeFont? {
        if let font = loaded[theme.fontFile] { return font }
        guard let url = Bundle.main.url(forResource: theme.fontFile, withExtension: nil), let font = ThemeFont(url: url) else { return nil }
        loaded[theme.fontFile] = font
        return font
    }

    static func font(_ theme: ThemeColors, size: CGFloat) -> Font {
        themeFont(theme)?.font(size: size) ?? .system(size: size, weight: .semibold)
    }
}

private struct TypeModifier: ViewModifier {
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.layout) private var layout
    @Environment(\.appTheme) private var theme
    let style: TypeStyle
    let size: CGFloat?
    let weight: Font.Weight?
    let themed: Bool

    func body(content: Content) -> some View {
        let traits = UITraitCollection(preferredContentSizeCategory: UIContentSizeCategory(dynamicTypeSize))
        let points = style.metrics.scaledValue(for: (size ?? style.size) * layout.scale, compatibleWith: traits)
        content.font(themed ? ThemeFonts.font(theme, size: points) : .system(size: points, weight: weight ?? style.weight))
    }
}

extension View {
    func type(_ style: TypeStyle, weight: Font.Weight? = nil) -> some View {
        modifier(TypeModifier(style: style, size: nil, weight: weight, themed: false))
    }

    func themeType(_ style: TypeStyle, size: CGFloat? = nil) -> some View {
        modifier(TypeModifier(style: style, size: size, weight: nil, themed: true))
    }
}

struct DigitText: View {
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.layout) private var layout
    let text: String
    var style: TypeStyle = .title
    var size: CGFloat?

    init(_ text: String, style: TypeStyle = .title, size: CGFloat? = nil) {
        self.text = text
        self.style = style
        self.size = size
    }

    var body: some View {
        let traits = UITraitCollection(preferredContentSizeCategory: UIContentSizeCategory(dynamicTypeSize))
        let cell = style.metrics.scaledValue(for: (size ?? style.size) * layout.scale, compatibleWith: traits) * 0.64
        HStack(alignment: .firstTextBaseline, spacing: 0) {
            ForEach(Array(text.enumerated()), id: \.offset) { _, character in
                Text(String(character)).frame(width: character.isNumber ? cell : nil)
            }
        }
        .themeType(style, size: size)
        .fixedSize()
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(text)
    }
}
