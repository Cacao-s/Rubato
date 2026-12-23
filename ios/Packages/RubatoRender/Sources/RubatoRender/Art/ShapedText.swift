import CoreText
import SwiftUI

struct ShapedText {
    let path: Path
    let width: CGFloat
    let ascent: CGFloat

    init(_ text: String, font: CTFont) {
        let line = CTLineCreateWithAttributedString(
            CFAttributedStringCreate(nil, text as CFString, [kCTFontAttributeName: font] as CFDictionary))
        let outline = CGMutablePath()
        for run in CTLineGetGlyphRuns(line) as? [CTRun] ?? [] {
            let count = CTRunGetGlyphCount(run)
            var glyphs = [CGGlyph](repeating: 0, count: count)
            var positions = [CGPoint](repeating: .zero, count: count)
            CTRunGetGlyphs(run, CFRange(), &glyphs)
            CTRunGetPositions(run, CFRange(), &positions)
            let attributes = CTRunGetAttributes(run) as? [CFString: Any]
            let runFont = attributes?[kCTFontAttributeName].map { $0 as! CTFont } ?? font
            for (glyph, position) in zip(glyphs, positions) {
                var flip = CGAffineTransform(a: 1, b: 0, c: 0, d: -1, tx: position.x, ty: -position.y)
                if let shape = CTFontCreatePathForGlyph(runFont, glyph, &flip) { outline.addPath(shape) }
            }
        }
        path = Path(outline)
        width = CTLineGetTypographicBounds(line, nil, nil, nil)
        ascent = CTFontGetAscent(font)
    }
}

extension Sprite {
    static let stringOutline = 0.16
    static let digitOutline = 0.12
    private static let fakeBoldDivisor: CGFloat = 34

    /// Drawn at the middle of its baseline.
    static func outlined(
        _ text: String, font: CTFont, outlineRatio: Double, bold: Bool = false, color: ThemeColor, outlineColor: ThemeColor, scale: CGFloat
    ) -> Sprite {
        let size = CTFontGetSize(font)
        let shaped = ShapedText(text, font: font)
        let edge = size * outlineRatio
        let bounds = shaped.path.boundingRect.insetBy(dx: -edge, dy: -edge).offsetBy(dx: -shaped.width / 2, dy: 0)
        return Sprite(bounds, scale: scale) {
            $0.at(-shaped.width / 2, 0) { cg in
                cg.stroke(shaped.path, outlineColor, width: edge)
                cg.fill(shaped.path, outlineColor)
                cg.fill(shaped.path, color)
                if bold {
                    cg.setLineJoin(.miter)
                    cg.setMiterLimit(4)
                    cg.setLineWidth(size / fakeBoldDivisor)
                    cg.setStrokeColor(color.cgColor())
                    cg.addPath(shaped.path.cgPath)
                    cg.strokePath()
                }
            }
        }
    }

    static func plain(_ shaped: ShapedText, color: ThemeColor, alpha: Double = 1, x: CGFloat = 0, scale: CGFloat) -> Sprite {
        Sprite(shaped.path.boundingRect.insetBy(dx: -1, dy: -1).offsetBy(dx: x, dy: 0), scale: scale) {
            $0.at(x, 0) { $0.fill(shaped.path, color, alpha) }
        }
    }
}

/// Labels in the system font, painted the first time they appear.
final class LabelCache {
    struct Label {
        let width: CGFloat
        let ascent: CGFloat
        fileprivate let sprite: Sprite
    }

    private struct Key: Hashable {
        let text: String
        let size: CGFloat
        let color: ThemeColor
        let alpha: Double
        let scale: CGFloat
    }

    private static let capacity = 32
    private var entries: [Key: Label] = [:]

    func label(_ text: String, size: CGFloat, color: ThemeColor, alpha: Double = 1, scale: CGFloat) -> Label {
        let key = Key(text: text, size: size, color: color, alpha: alpha, scale: scale)
        if let entry = entries[key] { return entry }
        if entries.count >= Self.capacity { entries.removeAll(keepingCapacity: true) }
        let shaped = ShapedText(text, font: ThemeFont.system(size: size))
        let entry = Label(width: shaped.width, ascent: shaped.ascent, sprite: .plain(shaped, color: color, alpha: alpha, scale: scale))
        entries[key] = entry
        return entry
    }

    func draw(
        _ context: inout GraphicsContext, _ text: String, size: CGFloat, at point: CGPoint, alignedRight: Bool = false,
        color: ThemeColor, alpha: Double = 1
    ) {
        if text.isEmpty { return }
        let label = label(text, size: size, color: color, alpha: alpha, scale: context.environment.displayScale)
        context.draw(label.sprite, at: CGPoint(x: alignedRight ? point.x - label.width : point.x, y: point.y), still: true)
    }
}
