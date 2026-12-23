import SwiftUI

public struct ThemeColor: Hashable, Sendable {
    public let argb: UInt32

    public init(_ argb: UInt32) {
        self.argb = argb
    }

    public var color: Color { color(alpha: 1) }

    public func color(alpha: Double) -> Color {
        Color(
            .sRGB,
            red: Double((argb >> 16) & 0xFF) / 255,
            green: Double((argb >> 8) & 0xFF) / 255,
            blue: Double(argb & 0xFF) / 255,
            opacity: Double(argb >> 24) / 255 * min(max(alpha, 0), 1))
    }

    func cgColor(alpha: Double = 1) -> CGColor {
        CGColor(
            srgbRed: CGFloat((argb >> 16) & 0xFF) / 255, green: CGFloat((argb >> 8) & 0xFF) / 255, blue: CGFloat(argb & 0xFF) / 255,
            alpha: CGFloat(argb >> 24) / 255 * min(max(alpha, 0), 1))
    }
}
