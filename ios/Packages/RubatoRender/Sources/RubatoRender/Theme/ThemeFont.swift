import CoreText
import SwiftUI

/// A theme's variable score font pinned to one weight on its `wght` axis.
///
/// ```swift
/// let url = Bundle.main.url(forResource: "outfit", withExtension: "ttf")!
/// let font = ThemeFont(url: url)
/// Text("0225000").font(font?.font(size: 28))
/// ```
public struct ThemeFont: @unchecked Sendable {
    private static let weightAxis = 0x7767_6874

    private let descriptor: CTFontDescriptor

    public init?(url: URL, weight: Double = AppTheme.fontWeight) {
        guard let all = CTFontManagerCreateFontDescriptorsFromURL(url as CFURL) as? [CTFontDescriptor], let base = all.first else {
            return nil
        }
        let variation = [kCTFontVariationAttribute: [Self.weightAxis: weight]] as CFDictionary
        descriptor = CTFontDescriptorCreateCopyWithAttributes(base, variation)
    }

    public func ctFont(size: CGFloat) -> CTFont {
        CTFontCreateWithFontDescriptor(descriptor, size, nil)
    }

    public func font(size: CGFloat) -> Font {
        Font(ctFont(size: size))
    }

    static func system(size: CGFloat) -> CTFont {
        CTFontCreateUIFontForLanguage(.system, size, nil) ?? CTFontCreateWithName("Helvetica" as CFString, size, nil)
    }
}
