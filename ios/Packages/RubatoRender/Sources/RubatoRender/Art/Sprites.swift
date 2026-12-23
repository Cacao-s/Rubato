import RubatoCore
import SwiftUI

enum Bitmap {
    static let colorSpace = CGColorSpace(name: CGColorSpace.sRGB)!

    /// `bounds` in points, y down, as in SwiftUI.
    static func make(_ bounds: CGRect, scale: CGFloat, opaque: Bool = false, paint: (CGContext) -> Void) -> CGImage? {
        let alpha: CGImageAlphaInfo = opaque ? .noneSkipFirst : .premultipliedFirst
        guard
            let context = CGContext(
                data: nil, width: Int((bounds.width * scale).rounded(.up)), height: Int((bounds.height * scale).rounded(.up)), bitsPerComponent: 8,
                bytesPerRow: 0, space: colorSpace, bitmapInfo: alpha.rawValue | CGBitmapInfo.byteOrder32Little.rawValue)
        else { return nil }
        context.translateBy(x: 0, y: CGFloat(context.height))
        context.scaleBy(x: scale, y: -scale)
        context.translateBy(x: -bounds.minX, y: -bounds.minY)
        paint(context)
        return context.makeImage()
    }
}

/// A shape painted once. `bounds` is where it lies around the point it is drawn at.
struct Sprite {
    fileprivate let image: Image?
    fileprivate let bounds: CGRect
    fileprivate let scale: CGFloat

    init(_ bounds: CGRect, scale: CGFloat, paint: (CGContext) -> Void) {
        let width = (bounds.width * scale).rounded(.up) / scale
        let height = (bounds.height * scale).rounded(.up) / scale
        let whole = CGRect(origin: bounds.origin, size: CGSize(width: width, height: height))
        image = Bitmap.make(whole, scale: scale, paint: paint).map { Image(decorative: $0, scale: scale) }
        self.bounds = whole
        self.scale = scale
    }
}

extension GraphicsContext {
    /// `still` puts the sprite on whole pixels so it stays as sharp as it was painted; leave it off for anything that glides.
    mutating func draw(_ sprite: Sprite, at point: CGPoint, scale: CGFloat = 1, alpha: Double = 1, still: Bool = false) {
        let bounds = sprite.bounds
        var origin = CGPoint(x: point.x + bounds.minX * scale, y: point.y + bounds.minY * scale)
        if still && scale == 1 {
            origin = CGPoint(x: (origin.x * sprite.scale).rounded() / sprite.scale, y: (origin.y * sprite.scale).rounded() / sprite.scale)
        }
        draw(sprite, in: CGRect(origin: origin, size: CGSize(width: bounds.width * scale, height: bounds.height * scale)), alpha: alpha)
    }

    mutating func draw(_ sprite: Sprite, in rect: CGRect, alpha: Double = 1) {
        guard let image = sprite.image, alpha > 0 else { return }
        let before = opacity
        opacity = before * min(alpha, 1)
        draw(image, in: rect)
        opacity = before
    }
}

/// The sprites of one theme at one size.
final class NoteSprites {
    enum Shape: Hashable {
        case head(NoteKind, facingRight: Bool, tinted: Bool, track: Bool)
        case follower(facingRight: Bool)
        case lineStop(facingRight: Bool)
        case holdBar(down: Bool)
        case glow, flake, dust, petal
    }

    private struct Key: Hashable {
        let shape: Shape
        let color: ThemeColor
        let alpha: Double
    }

    private static let spread = 1.3

    let art: any NoteArt
    let scale: CGFloat
    let radius: CGFloat
    private var sprites: [Key: Sprite] = [:]

    init(art: any NoteArt, layout: PlayLayout, scale: CGFloat) {
        self.art = art
        self.scale = scale
        radius = layout.length(Geometry.noteRadius)
    }

    func sprite(_ shape: Shape, _ color: ThemeColor, alpha: Double = 1, bounds: CGRect, paint: (CGContext) -> Void) -> Sprite {
        let key = Key(shape: shape, color: color, alpha: alpha)
        if let sprite = sprites[key] { return sprite }
        let sprite = Sprite(bounds, scale: scale, paint: paint)
        sprites[key] = sprite
        return sprite
    }

    func head(_ kind: NoteKind, facingRight: Bool, color: ThemeColor, alpha: Double, tinted: Bool = false, track: Bool = false) -> Sprite {
        sprite(
            .head(kind, facingRight: facingRight, tinted: tinted, track: track), color, alpha: alpha, bounds: .around(radius * Self.spread)
        ) {
            art.paintHead($0, kind, radius: radius, facingRight: facingRight, color: color, alpha: alpha, tinted: tinted)
            if track { $0.stroke(.circle(.zero, radius * 1.08), color, alpha * 0.2, width: radius / 6) }
        }
    }

    func follower(facingRight: Bool, color: ThemeColor) -> Sprite {
        sprite(.follower(facingRight: facingRight), color, bounds: .around(radius * Self.spread)) {
            art.paintFollower($0, radius: radius, facingRight: facingRight)
        }
    }

    func prepare(_ theme: ThemeColors) {
        for kind in [NoteKind.tap, .hold, .line] {
            for facingRight in kind == .line ? [true, false] : [true] {
                for alpha in [1, AppTheme.nextPassAlpha] {
                    _ = head(kind, facingRight: facingRight, color: theme.noteColor(kind), alpha: alpha, track: art.showsRingTrack)
                }
                _ = head(kind, facingRight: facingRight, color: theme.miss, alpha: 0.6, tinted: true)
            }
        }
        for facingRight in [true, false] { _ = follower(facingRight: facingRight, color: theme.line) }
    }
}
