import RubatoCore
import SwiftUI

struct LineShape {
    let head: CGPoint
    let points: [CGPoint]
    let segments: [Path]

    init(_ note: LineNote, sweep: Sweep, layout: PlayLayout) {
        head = layout.point(note.x, sweep.yAt(note.t))
        points = note.points.map { layout.point($0.x, sweep.yAt($0.t)) }
        segments = note.legs(sweep).map { leg in
            Path { path in path.addLines(leg.map { layout.point($0.x, $0.y) }) }
        }
    }

    var headFacesRight: Bool { (points.first?.x ?? head.x) >= head.x }
}

/// `paint` functions run once and end up in a sprite; `draw` functions run on every frame.
protocol NoteArt {
    var showsRingTrack: Bool { get }

    func paintBackground(_ cg: CGContext, layout: PlayLayout, image: CGImage?)
    func paintHead(_ cg: CGContext, _ kind: NoteKind, radius: CGFloat, facingRight: Bool, color: ThemeColor, alpha: Double, tinted: Bool)
    func paintFollower(_ cg: CGContext, radius: CGFloat, facingRight: Bool)

    func drawJudgeLine(_ context: inout GraphicsContext, _ sprites: NoteSprites, layout: PlayLayout, y: CGFloat)
    func drawHoldBar(
        _ context: inout GraphicsContext, _ sprites: NoteSprites, cx: CGFloat, width: CGFloat, headY: CGFloat, tailY: CGFloat,
        color: ThemeColor, alpha: Double, fade: Double, tinted: Bool)
    func drawLineBody(
        _ context: inout GraphicsContext, _ sprites: NoteSprites, _ shape: LineShape, layout: PlayLayout, color: ThemeColor, alpha: Double, fade: Double)
    func drawBurst(_ context: inout GraphicsContext, _ sprites: NoteSprites, at center: CGPoint, layout: PlayLayout, progress: Double, grade: Grade)
}

extension ThemeColors {
    func makeArt(_ layout: PlayLayout) -> any NoteArt {
        switch art {
        case .starTrail: StarTrailArt(theme: self)
        case .firstSnow: SnowArt(layout: layout)
        }
    }
}

struct HoldBar {
    let start: Double
    let end: Double
    let sign: Double
    let overflows: Bool

    init?(_ note: HoldNote, sweep: Sweep, consumedMs: Double = 0) {
        sign = sweep.directionAt(Double(note.t)) == .down ? 1 : -1
        let speed = (sweep.yBot - sweep.yTop) / sweep.passMs
        let head = sweep.yAt(note.t)
        let tail = head + sign * Double(note.durationMs) * speed
        start = (head + sign * max(consumedMs, 0) * speed).clamped(0, 1)
        end = tail.clamped(0, 1)
        overflows = tail < 0 || tail > 1
        if (end - start) * sign <= 0 { return nil }
    }

    func draw(
        _ context: inout GraphicsContext, _ sprites: NoteSprites, x: Double, layout: PlayLayout, theme: ThemeColors,
        color: ThemeColor, alpha: Double, fade: Double = 1, tinted: Bool
    ) {
        let cx = layout.px(x)
        let width = layout.length(Geometry.holdWidth)
        sprites.art.drawHoldBar(
            &context, sprites, cx: cx, width: width, headY: layout.py(start), tailY: layout.py(end), color: color, alpha: alpha, fade: fade,
            tinted: tinted)
        guard overflows else { return }
        let s = CGFloat(sign)
        let edgeY = layout.py(end) - s * layout.length(0.03)
        let a = width / 2 * 0.9
        let arrow = Path.polygon([
            CGPoint(x: cx - a, y: edgeY - s * a * 0.5),
            CGPoint(x: cx + a, y: edgeY - s * a * 0.5),
            CGPoint(x: cx, y: edgeY + s * a * 0.6),
        ])
        context.fill(arrow, theme.hud, 0.9 * alpha * fade)
    }
}

extension Comparable {
    func clamped(_ low: Self, _ high: Self) -> Self { min(max(self, low), high) }
}
