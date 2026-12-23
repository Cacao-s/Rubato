import RubatoRender
import SwiftUI

extension ThemeColor {
    func mixed(with other: ThemeColor, by amount: Double) -> ThemeColor {
        func channel(_ shift: UInt32) -> UInt32 {
            let a = Double((argb >> shift) & 0xFF)
            let b = Double((other.argb >> shift) & 0xFF)
            return UInt32((a + (b - a) * amount).rounded()) << shift
        }
        return ThemeColor(0xFF00_0000 | channel(16) | channel(8) | channel(0))
    }
}

extension ThemeColors {
    var text: Color { hud.color }
    var secondaryText: Color { subtle.color }
    var tint: Color { accent.color }
    var onTint: Color { onAccent.color }
    var warning: Color { (bright ? good : good.mixed(with: hud, by: 0.35)).color }

    var panel: Color { bright ? Color.white.opacity(0.6) : hud.color(alpha: 0.07) }
    var control: Color { hud.color(alpha: bright ? 0.08 : 0.12) }
    var selection: Color { bright ? bgBottom.mixed(with: hud, by: 0.04).color : hud.color(alpha: 0.13) }
    var hairline: Color { hud.color(alpha: bright ? 0.14 : 0.16) }
    var floating: Color { (bright ? bgTop.mixed(with: ThemeColor(0xFFFF_FFFF), by: 0.6) : bgTop.mixed(with: hud, by: 0.12)).color }
    var imageOutline: Color { bright ? Color.black.opacity(0.1) : Color.white.opacity(0.1) }

    func backdrop(at position: Double) -> ThemeColor { bgTop.mixed(with: bgBottom, by: min(max(position, 0), 1)) }

    var fontCenterShift: CGFloat { fontFile == "josefin_sans.ttf" ? 0.1 : 0 }
}

struct Backdrop: View {
    @Environment(\.appTheme) private var theme

    var body: some View {
        LinearGradient(colors: [theme.bgTop.color, theme.bgBottom.color], startPoint: .top, endPoint: .bottom)
            .ignoresSafeArea()
    }
}
