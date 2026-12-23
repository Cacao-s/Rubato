import RubatoCore
import SwiftUI

struct StarTrailArt: NoteArt {
    private static let particles = (0..<8).map { i in
        let angle = Double(i) * 2 * .pi / 8 + 0.4
        return CGPoint(x: cos(angle), y: sin(angle))
    }

    let theme: ThemeColors
    let showsRingTrack = false

    func paintBackground(_ cg: CGContext, layout: PlayLayout, image: CGImage?) {
        let size = layout.surfaceSize
        guard let image else {
            cg.fillLinear(
                CGRect(origin: .zero, size: size), [ColorStop(theme.bgTop, at: 0), ColorStop(theme.bgBottom, at: 1)],
                from: .zero, to: CGPoint(x: 0, y: size.height))
            return
        }
        let imageSize = CGSize(width: image.width, height: image.height)
        let scale = max(size.width / imageSize.width, size.height / imageSize.height)
        let drawn = CGSize(width: imageSize.width * scale, height: imageSize.height * scale)
        cg.drawUpright(
            image,
            in: CGRect(x: (size.width - drawn.width) / 2, y: (size.height - drawn.height) / 2, width: drawn.width, height: drawn.height))
    }

    func paintHead(_ cg: CGContext, _ kind: NoteKind, radius: CGFloat, facingRight: Bool, color: ThemeColor, alpha: Double, tinted: Bool) {
        cg.fill(.circle(.zero, radius * 1.15), color, 0.22 * alpha)
        cg.fill(.circle(.zero, radius * 0.78), color, 0.85 * alpha)
        cg.fill(.circle(.zero, radius * 0.28), theme.hud, 0.9 * alpha)
    }

    func paintFollower(_ cg: CGContext, radius: CGFloat, facingRight: Bool) {
        cg.fill(.circle(.zero, radius * 0.9), theme.line, 0.35)
        cg.stroke(.circle(.zero, radius * 0.9), theme.hud, 0.9, width: radius / 6)
    }

    func drawJudgeLine(_ context: inout GraphicsContext, _ sprites: NoteSprites, layout: PlayLayout, y: CGFloat) {
        let w = layout.surfaceSize.width
        let glow = layout.length(0.018)
        let core = layout.length(0.0035)
        context.fill(.rect(0, y - glow, w, y + glow), theme.judgeLine, 0.10)
        context.fill(.rect(0, y - glow / 2.5, w, y + glow / 2.5), theme.judgeLine, 0.18)
        context.fill(.rect(0, y - core, w, y + core), theme.judgeLine)
    }

    func drawHoldBar(
        _ context: inout GraphicsContext, _ sprites: NoteSprites, cx: CGFloat, width: CGFloat, headY: CGFloat, tailY: CGFloat,
        color: ThemeColor, alpha: Double, fade: Double, tinted: Bool
    ) {
        let half = width / 2
        let top = min(headY, tailY)
        let bottom = max(headY, tailY)
        context.fill(.rect(cx - half, top, cx + half, bottom), color, 0.30 * alpha * fade)
        context.fill(.rect(cx - half * 0.3, top, cx + half * 0.3, bottom), color, 0.75 * alpha * fade)
    }

    func drawLineBody(
        _ context: inout GraphicsContext, _ sprites: NoteSprites, _ shape: LineShape, layout: PlayLayout, color: ThemeColor, alpha: Double, fade: Double
    ) {
        let band = layout.length(Geometry.lineWidth)
        let core = layout.length(0.006)
        for segment in shape.segments {
            context.stroke(segment, color, 0.30 * alpha * fade, width: band)
            context.stroke(segment, color, 0.95 * alpha * fade, width: core)
        }
        let dot = layout.length(Geometry.lineDotRadius)
        let sprite = sprites.sprite(.lineStop(facingRight: true), color, alpha: alpha, bounds: .around(dot * 1.1)) {
            $0.fill(.circle(.zero, dot), color, 0.95 * alpha)
        }
        for point in shape.points { context.draw(sprite, at: point, alpha: fade, still: true) }
    }

    func drawBurst(_ context: inout GraphicsContext, _ sprites: NoteSprites, at center: CGPoint, layout: PlayLayout, progress p: Double, grade: Grade) {
        let r = layout.length(Geometry.noteRadius)
        let color = theme.gradeColor(grade)
        context.strokeRing(center: center, radius: r * (0.9 + 0.9 * p), color, 0.8 * (1 - p), width: layout.length(0.008))
        let spark = sprites.sprite(.dust, color, bounds: .around(r * 0.1)) { $0.fill(.circle(.zero, r * 0.09), color) }
        let distance = r * (0.6 + 1.4 * p)
        for unit in Self.particles {
            context.draw(
                spark, at: CGPoint(x: center.x + unit.x * distance, y: center.y + unit.y * distance), scale: 1 - p, alpha: 1 - p)
        }
    }
}
