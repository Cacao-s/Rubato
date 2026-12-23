import RubatoCore
import SwiftUI

/// Draws the First Snow theme: camellias, snowflakes, ice bars, sparrows and the snowy backdrop.
///
/// Shapes live in design units, where the play area is 900 units tall and a note's radius is ``noteUnits``.
///
/// ```swift
/// let art = SnowArt(pixelsPerUnit: radius / SnowArt.noteUnits)
/// Canvas { context, size in
///     art.drawTap(&context, x: size.width / 2, y: 20, scale: radius / SnowArt.noteUnits, color: AppTheme.firstSnow.tap, alpha: 1)
/// }
/// ```
public struct SnowArt: NoteArt {
    public static let designHeight = 900.0
    public static let noteUnits = 54.0
    private static let sideWidth = 1600.0
    private static let holdUnits = 62.0

    let showsRingTrack = true
    private let k: CGFloat

    public init(pixelsPerUnit: CGFloat) {
        k = pixelsPerUnit
    }

    public init(layout: PlayLayout) {
        k = layout.length(1) / Self.designHeight
    }

    // MARK: Backdrop

    func paintBackground(_ cg: CGContext, layout: PlayLayout, image: CGImage?) {
        let size = layout.surfaceSize
        cg.fillLinear(CGRect(origin: .zero, size: size), Shades.sky, from: .zero, to: CGPoint(x: 0, y: size.height))
        if let image {
            cg.drawUpright(image, in: CGRect(x: layout.leftEdge, y: layout.topEdge, width: layout.playWidth, height: layout.playHeight))
            return
        }
        cg.at(0, layout.topEdge, scaleX: 1360 * k, scaleY: 765 * k) { c in
            c.clipped(to: CGRect(0, 0, 1, 1)) { c.fillRadial(Shades.dawn, radius: 1) }
        }
        cg.at(0, layout.topEdge, scaleX: k, scaleY: k, draw: paintLeftDecor)
        cg.at(size.width - Self.sideWidth * k, layout.topEdge, scaleX: k, scaleY: k, draw: paintRightDecor)
    }

    private func paintLeftDecor(_ c: CGContext) {
        blob(c, 60, 820, 200, 50)
        blob(c, 20, 470, 50, 140)
        let branch = FirstSnowTheme.branch
        twig(c, branch, 7, 1, (-10, 120), (70, 110), (150, 70))
        twig(c, branch, 4, 1, (60, 112), (96, 150), (132, 156))
        twig(c, branch, 3, 1, (110, 86), (134, 60), (168, 54))
        twig(c, Shades.white, 5, 0.95, (-10, 115), (70, 105), (150, 65))
        twig(c, Shades.white, 3, 0.95, (60, 107), (96, 145), (132, 151))
        leaf(c, 30, 560, 44, 21, -30)
        leaf(c, 92, 610, 40, 19, 25)
        leaf(c, 38, 672, 46, 21, 10)
        leaf(c, 116, 540, 32, 15, -50)
        leaf(c, 22, 740, 40, 18, -10)
        for (x, y, s) in [(66.0, 576.0, 0.44), (132, 640, 0.34), (40, 700, 0.30)] {
            c.at(x, y, scaleX: s, scaleY: s) { paintCamellia($0, FirstSnowTheme.tap, 1, tinted: false, edge: 1.9) }
        }
    }

    private func paintRightDecor(_ c: CGContext) {
        blob(c, 1520, 790, 220, 46)
        blob(c, 1580, 420, 60, 160)
        twig(c, FirstSnowTheme.branch, 7, 1, (1610, 150), (1530, 130), (1452, 96))
        twig(c, FirstSnowTheme.branch, 4, 1, (1530, 134), (1500, 168), (1462, 176))
        twig(c, Shades.white, 5, 0.95, (1610, 145), (1530, 125), (1452, 91))
        c.at(1500, 104, scaleX: 0.24, scaleY: 0.24) { paintSparrow($0, FirstSnowTheme.line, 0.55) }
        c.at(1546, 118, scaleX: -0.22, scaleY: 0.22) { paintSparrow($0, FirstSnowTheme.line, 0.55) }
        for (x, y) in [(1440.0, 780.0), (1470, 760), (1500, 782), (1530, 762)] {
            let foot = CGPoint(x: x, y: y)
            let print = Path {
                for (dx, dy) in [(0.0, -12.0), (-7, -9), (7, -9)] {
                    $0.move(to: foot)
                    $0.addLine(to: CGPoint(x: x + dx, y: y + dy))
                }
            }
            c.stroke(print, FirstSnowTheme.footprint, width: 2.4)
        }
    }

    private func blob(_ c: CGContext, _ cx: CGFloat, _ cy: CGFloat, _ rx: CGFloat, _ ry: CGFloat) {
        c.at(cx, cy, scaleX: rx * 1.2, scaleY: ry * 1.2) { $0.fillRadial(Shades.blob, radius: 1) }
    }

    private func twig(
        _ c: CGContext, _ color: ThemeColor, _ width: CGFloat, _ alpha: Double,
        _ from: (CGFloat, CGFloat), _ control: (CGFloat, CGFloat), _ to: (CGFloat, CGFloat)
    ) {
        let path = Path {
            $0.move(to: CGPoint(x: from.0, y: from.1))
            $0.addQuadCurve(to: CGPoint(x: to.0, y: to.1), control: CGPoint(x: control.0, y: control.1))
        }
        c.stroke(path, color, alpha, width: width)
    }

    private func leaf(_ c: CGContext, _ cx: CGFloat, _ cy: CGFloat, _ rx: CGFloat, _ ry: CGFloat, _ degrees: Double) {
        c.at(cx, cy, degrees: degrees) { $0.fill(.oval(0, 0, rx, ry), FirstSnowTheme.leaf, 0.75) }
    }

    // MARK: Shapes, in design units around the origin

    private func paintCamellia(_ c: CGContext, _ color: ThemeColor, _ alpha: Double, tinted: Bool, edge: CGFloat = 1.5) {
        for petal in Shapes.petals { c.fill(petal, color, alpha) }
        for petal in Shapes.innerPetals { c.fill(petal, tinted ? Shades.black : Shades.innerPetal, 0.35 * alpha) }
        c.stroke(Shapes.petalEdge, Shades.white, 0.35 * alpha, width: edge)
        c.fill(Shapes.pistil, tinted ? Shades.grayPistil : FirstSnowTheme.gold, alpha)
        for grain in Shapes.pollen { c.fill(grain, tinted ? Shades.grayPollen : FirstSnowTheme.goldLight, alpha) }
    }

    private func paintSnowflake(_ c: CGContext, _ color: ThemeColor, _ alpha: Double, tinted: Bool) {
        c.fill(Shapes.outerHexagon, color, 0.14 * alpha)
        for arm in Shapes.arms { c.stroke(arm, color, alpha, width: 9) }
        c.fill(Shapes.innerHexagon, color, alpha)
        c.fill(Shapes.snowflakeCore, tinted ? Shades.grayPistil : FirstSnowTheme.gold, alpha)
    }

    private func paintSparrow(_ c: CGContext, _ color: ThemeColor, _ alpha: Double) {
        c.fill(Shapes.tail, color, alpha)
        c.fill(Shapes.body, color, alpha)
        c.fill(Shapes.headBall, color, alpha)
        c.fill(Shapes.wing, Shades.black, 0.18 * alpha)
        c.fill(Shapes.belly, Shades.white, 0.2 * alpha)
        c.fill(Shapes.cheek, Shades.cheek, alpha)
        c.fill(Shapes.eye, Shades.eye, alpha)
        c.fill(Shapes.beak, Shades.beak, alpha)
    }

    private func paintHoldBar(_ c: CGContext, _ color: ThemeColor, _ alpha: Double) {
        func column(_ left: CGFloat, _ right: CGFloat, _ opacity: Double) {
            c.fillLinear(CGRect(left, 0, right, 1), Self.fading(color, opacity * alpha), from: .zero, to: CGPoint(x: 0, y: 1))
        }
        column(0, 62, 0.07)
        column(0, 14, 0.30)
        column(48, 62, 0.30)
        column(14, 48, 0.10)
        column(13, 15, 0.5)
        column(47, 49, 0.5)
    }

    private static func fading(_ color: ThemeColor, _ alpha: Double) -> [ColorStop] {
        [ColorStop(color, alpha, at: 0), ColorStop(color, alpha * 0.12, at: 1)]
    }

    // MARK: Samples

    public func drawTap(
        _ context: inout GraphicsContext, x: CGFloat, y: CGFloat, scale: CGFloat, color: ThemeColor, alpha: Double, tinted: Bool = false
    ) {
        context.withCGContext { $0.at(x, y, scaleX: scale, scaleY: scale) { paintCamellia($0, color, alpha, tinted: tinted) } }
    }

    public func drawHoldHead(
        _ context: inout GraphicsContext, x: CGFloat, y: CGFloat, scale: CGFloat, color: ThemeColor, alpha: Double, tinted: Bool = false
    ) {
        context.withCGContext { $0.at(x, y, scaleX: scale, scaleY: scale) { paintSnowflake($0, color, alpha, tinted: tinted) } }
    }

    public func drawSparrow(
        _ context: inout GraphicsContext, x: CGFloat, y: CGFloat, scale: CGFloat, facingRight: Bool, color: ThemeColor, alpha: Double
    ) {
        context.withCGContext { $0.at(x, y, scaleX: facingRight ? scale : -scale, scaleY: scale) { paintSparrow($0, color, alpha) } }
    }

    public func drawHoldBar(
        _ context: inout GraphicsContext, cx: CGFloat, width: CGFloat, headY: CGFloat, tailY: CGFloat,
        color: ThemeColor, alpha: Double, tinted: Bool = false
    ) {
        if headY == tailY { return }
        context.withCGContext {
            $0.at(cx - width / 2, headY, scaleX: width / Self.holdUnits, scaleY: tailY - headY) { paintHoldBar($0, color, alpha) }
        }
        drawHoldMarks(&context, cx: cx, width: width, headY: headY, tailY: tailY, color: color, alpha: alpha, tinted: tinted)
    }

    public func drawLineSegment(_ context: inout GraphicsContext, _ segment: Path, color: ThemeColor, alpha: Double) {
        context.stroke(segment, color, 0.12 * alpha, width: 22.5 * k)
        context.stroke(segment, color, 0.95 * alpha, width: 4 * k)
        context.withTransform({ $0.translateBy(x: 0, y: -4 * k) }) { $0.stroke(segment, Shades.white, 0.9 * alpha, width: 2.5 * k) }
    }

    // MARK: Play

    func paintHead(_ cg: CGContext, _ kind: NoteKind, radius: CGFloat, facingRight: Bool, color: ThemeColor, alpha: Double, tinted: Bool) {
        let unit = radius / Self.noteUnits
        switch kind {
        case .tap: cg.at(0, 0, scaleX: unit, scaleY: unit) { paintCamellia($0, color, alpha, tinted: tinted) }
        case .hold: cg.at(0, 0, scaleX: unit, scaleY: unit) { paintSnowflake($0, color, alpha, tinted: tinted) }
        case .line:
            let size = unit * 0.82
            cg.at(2 * unit, 4 * unit, scaleX: facingRight ? size : -size, scaleY: size) { paintSparrow($0, color, alpha) }
        }
    }

    func paintFollower(_ cg: CGContext, radius: CGFloat, facingRight: Bool) {
        paintHead(cg, .line, radius: radius, facingRight: facingRight, color: FirstSnowTheme.line, alpha: 1, tinted: false)
        cg.stroke(.circle(.zero, radius * 1.08), FirstSnowTheme.line, 0.9, width: radius / 6)
    }

    func drawJudgeLine(_ context: inout GraphicsContext, _ sprites: NoteSprites, layout: PlayLayout, y: CGFloat) {
        let w = layout.surfaceSize.width
        let glow = sprites.sprite(.glow, FirstSnowTheme.frost, bounds: CGRect(0, -60 * k, w, 60 * k)) {
            $0.at(0, 0, scaleX: 480 * k, scaleY: 60 * k) { $0.fillRadial(Shades.warm, radius: 1) }
            $0.fillLinear(CGRect(0, -20 * k, w, 20 * k), Shades.glow, from: CGPoint(x: 0, y: -20 * k), to: CGPoint(x: 0, y: 20 * k))
        }
        context.draw(glow, at: CGPoint(x: 0, y: y), still: true)
        context.fill(.rect(0, y - 1.5 * k, w, y + 1.5 * k), FirstSnowTheme.judgeLine)
    }

    func drawHoldBar(
        _ context: inout GraphicsContext, _ sprites: NoteSprites, cx: CGFloat, width: CGFloat, headY: CGFloat, tailY: CGFloat,
        color: ThemeColor, alpha: Double, fade: Double, tinted: Bool
    ) {
        if headY == tailY { return }
        let height: CGFloat = 64
        let down = tailY > headY
        let bar = sprites.sprite(.holdBar(down: down), color, alpha: alpha, bounds: CGRect(0, 0, width, height)) {
            $0.at(0, down ? 0 : height, scaleX: width / Self.holdUnits, scaleY: down ? height : -height) { paintHoldBar($0, color, alpha) }
        }
        context.draw(bar, in: CGRect(cx - width / 2, min(headY, tailY), cx + width / 2, max(headY, tailY)), alpha: fade)
        drawHoldMarks(&context, cx: cx, width: width, headY: headY, tailY: tailY, color: color, alpha: alpha * fade, tinted: tinted)
    }

    private func drawHoldMarks(
        _ context: inout GraphicsContext, cx: CGFloat, width: CGFloat, headY: CGFloat, tailY: CGFloat, color: ThemeColor, alpha: Double, tinted: Bool
    ) {
        let u = width / Self.holdUnits
        let length = abs(tailY - headY) / u
        context.withTransform({
            $0.translateBy(x: cx - width / 2, y: headY)
            $0.scaleBy(x: u, y: tailY > headY ? u : -u)
        }) { c in
            let rings = min(Int(((length - 15) / 30).rounded(.up)), Shapes.rings.count)
            if rings > 0 {
                let fading = Gradient(colors: [color.color(alpha: 0.35 * alpha), color.color(alpha: 0.35 * alpha * 0.12)])
                c.stroke(
                    Shapes.rings[rings - 1], with: .linearGradient(fading, startPoint: .zero, endPoint: CGPoint(x: 0, y: length)),
                    style: StrokeStyle(lineWidth: 1.6, lineCap: .round))
            }
            if !tinted && length > 50 {
                c.stroke(.segment(CGPoint(x: 5, y: 50), CGPoint(x: 5, y: min(310, length))), FirstSnowTheme.gold, 0.7 * alpha, width: 3)
            }
        }
    }

    func drawLineBody(
        _ context: inout GraphicsContext, _ sprites: NoteSprites, _ shape: LineShape, layout: PlayLayout, color: ThemeColor, alpha: Double, fade: Double
    ) {
        for segment in shape.segments { drawLineSegment(&context, segment, color: color, alpha: alpha * fade) }
        let unit = layout.length(Geometry.noteRadius) / Self.noteUnits
        let size = unit * 0.42
        var previousX = shape.head.x
        for point in shape.points {
            let facingRight = point.x >= previousX
            let bird = sprites.sprite(.lineStop(facingRight: facingRight), color, alpha: alpha, bounds: .around(70 * size)) {
                $0.at(0, 0, scaleX: facingRight ? size : -size, scaleY: size) { paintSparrow($0, color, alpha) }
            }
            context.draw(bird, at: CGPoint(x: point.x, y: point.y - 8 * unit), alpha: fade, still: true)
            previousX = point.x
        }
    }

    func drawBurst(_ context: inout GraphicsContext, _ sprites: NoteSprites, at center: CGPoint, layout: PlayLayout, progress p: Double, grade: Grade) {
        let r = layout.length(Geometry.noteRadius)
        let s = r / Self.noteUnits
        let fade = 1 - p
        context.strokeRing(center: center, radius: r * (0.9 + 0.9 * p), FirstSnowTheme.frost, 0.7 * fade, width: 3 * s)
        let distance = r * (0.6 + 1.4 * p)
        let flake = sprites.sprite(.flake, FirstSnowTheme.flake, bounds: .around(13 * s * 1.2)) {
            $0.at(0, 0, scaleX: s * 1.2, scaleY: s * 1.2) { $0.stroke(Shapes.miniFlake, FirstSnowTheme.flake, width: 2.6) }
        }
        let dust = sprites.sprite(.dust, FirstSnowTheme.dust, bounds: .around(6 * s)) { $0.fill(.circle(.zero, 5 * s), FirstSnowTheme.dust) }
        for i in 0..<6 {
            context.draw(flake, at: center.moved(distance, degrees: 60 * Double(i)), scale: i % 2 == 0 ? 1 : 0.8, alpha: fade)
            context.draw(dust, at: center.moved(distance * 0.73, degrees: 30 + 60 * Double(i)), scale: i % 2 == 0 ? 1 : 0.8, alpha: fade)
        }
        guard grade == .perfect else { return }
        let petal = sprites.sprite(.petal, FirstSnowTheme.tap, bounds: .around(12 * s)) { $0.at(0, 0, scaleX: s, scaleY: s) { $0.fill(Shapes.fallenPetal, FirstSnowTheme.tap) } }
        for degrees in [45.0, 215.0] {
            let position = center.moved(distance * 1.4, degrees: degrees)
            context.withTransform({
                $0.translateBy(x: position.x, y: position.y)
                $0.rotate(by: .degrees(degrees - 10))
            }) { $0.draw(petal, at: .zero, alpha: fade) }
        }
    }
}

extension CGPoint {
    fileprivate func moved(_ distance: CGFloat, degrees: Double) -> CGPoint {
        let angle = degrees * .pi / 180
        return CGPoint(x: x + cos(angle) * distance, y: y + sin(angle) * distance)
    }
}

private enum Shades {
    static let white = ThemeColor(0xFFFF_FFFF)
    static let black = ThemeColor(0xFF00_0000)
    static let innerPetal = ThemeColor(0xFF5A_0F26)
    static let grayPistil = ThemeColor(0xFFD9_D7DC)
    static let grayPollen = ThemeColor(0xFFEF_EEF1)
    static let cheek = ThemeColor(0xFFF2_EEE8)
    static let eye = ThemeColor(0xFF1A_1008)
    static let beak = ThemeColor(0xFF2E_1A0C)

    static let sky = [
        ColorStop(ThemeColor(0xFFE9_EEF5), at: 0), ColorStop(FirstSnowTheme.bgTop, at: 0.18), ColorStop(FirstSnowTheme.bgTop, at: 0.78),
        ColorStop(FirstSnowTheme.bgBottom, at: 1),
    ]
    static let dawn = [
        ColorStop(FirstSnowTheme.dawn, 0.85, at: 0), ColorStop(ThemeColor(0xFFFF_E8CC), 0.4, at: 0.45), ColorStop(ThemeColor(0xFFFF_E8CC), 0, at: 1),
    ]
    static let blob = [ColorStop(FirstSnowTheme.shadowBlob, 0.75, at: 0), ColorStop(FirstSnowTheme.shadowBlob, 0, at: 1)]
    static let warm = [ColorStop(FirstSnowTheme.lineWarm, 0.6, at: 0), ColorStop(FirstSnowTheme.lineWarm, 0, at: 1)]
    static let glow = [ColorStop(FirstSnowTheme.frost, 0, at: 0), ColorStop(FirstSnowTheme.frost, 0.5, at: 0.5), ColorStop(FirstSnowTheme.frost, 0, at: 1)]
}

private enum Shapes {
    static let petals = petalRing(distance: 25, radius: 25)
    static let innerPetals = petalRing(distance: 13, radius: 14)
    static let petalEdge = Path.circle(.zero, 24)
    static let pistil = Path.circle(.zero, 12)
    static let pollen = [(-5.0, -4.0), (5, -3), (0, 5)].map { Path.circle(CGPoint(x: $0.0, y: $0.1), 2.6) }
    static let fallenPetal = Path.oval(0, 0, 11, 7)

    static let outerHexagon = hexagon(46)
    static let innerHexagon = hexagon(14)
    static let snowflakeCore = Path.circle(.zero, 5.5)
    static let arms: [Path] = {
        let arm = strokes([
            ((0, 0), (0, -50)), ((0, -20), (-14, -33)), ((0, -20), (14, -33)), ((0, -35), (-10, -45)), ((0, -35), (10, -45)),
        ])
        return (0..<6).map { arm.applying(CGAffineTransform(rotationAngle: Double($0) * .pi / 3)) }
    }()
    static let miniFlake = strokes([((0, -11), (0, 11)), ((-9.5, -5.5), (9.5, 5.5)), ((-9.5, 5.5), (9.5, -5.5))])

    static let rings: [Path] = {
        var path = Path()
        return (0..<48).map { index in
            let y = 15 + 30 * CGFloat(index)
            path.move(to: CGPoint(x: 14, y: y))
            path.addLine(to: CGPoint(x: 48, y: y))
            return path
        }
    }()

    static let tail = Path.polygon([CGPoint(x: -40, y: 8), CGPoint(x: -68, y: -6), CGPoint(x: -62, y: 22)])
    static let body = Path.oval(-4, 8, 46, 38)
    static let headBall = Path.circle(CGPoint(x: 24, y: -20), 26)
    static let wing = Path.oval(-14, 4, 24, 15)
    static let belly = Path.oval(4, 28, 28, 13)
    static let cheek = Path.oval(30, -12, 12, 8)
    static let eye = Path.circle(CGPoint(x: 32, y: -26), 4)
    static let beak = Path.polygon([CGPoint(x: 48, y: -24), CGPoint(x: 62, y: -19), CGPoint(x: 48, y: -14)])

    private static func petalRing(distance: CGFloat, radius: CGFloat) -> [Path] {
        (0..<5).map { .circle(CGPoint.zero.moved(distance, degrees: -90 + 72 * Double($0)), radius) }
    }

    private static func hexagon(_ radius: CGFloat) -> Path {
        .polygon((0..<6).map { CGPoint.zero.moved(radius, degrees: -90 + 60 * Double($0)) })
    }

    private static func strokes(_ lines: [((CGFloat, CGFloat), (CGFloat, CGFloat))]) -> Path {
        Path {
            for (from, to) in lines {
                $0.move(to: CGPoint(x: from.0, y: from.1))
                $0.addLine(to: CGPoint(x: to.0, y: to.1))
            }
        }
    }
}
