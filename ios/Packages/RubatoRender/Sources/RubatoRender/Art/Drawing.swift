import RubatoCore
import SwiftUI

struct ColorStop {
    let color: ThemeColor
    let alpha: Double
    let location: CGFloat

    init(_ color: ThemeColor, _ alpha: Double = 1, at location: CGFloat) {
        self.color = color
        self.alpha = alpha
        self.location = location
    }
}

extension CGContext {
    func fill(_ path: Path, _ color: ThemeColor, _ alpha: Double = 1) {
        setFillColor(color.cgColor(alpha: alpha))
        addPath(path.cgPath)
        fillPath()
    }

    func stroke(_ path: Path, _ color: ThemeColor, _ alpha: Double = 1, width: CGFloat) {
        setStrokeColor(color.cgColor(alpha: alpha))
        setLineWidth(width)
        setLineCap(.round)
        setLineJoin(.round)
        addPath(path.cgPath)
        strokePath()
    }

    func fillLinear(_ rect: CGRect, _ stops: [ColorStop], from: CGPoint, to: CGPoint) {
        clipped(to: rect) {
            if let gradient = CGGradient.make(stops) {
                drawLinearGradient(gradient, start: from, end: to, options: [.drawsBeforeStartLocation, .drawsAfterEndLocation])
            }
        }
    }

    func fillRadial(_ stops: [ColorStop], radius: CGFloat) {
        if let gradient = CGGradient.make(stops) {
            drawRadialGradient(gradient, startCenter: .zero, startRadius: 0, endCenter: .zero, endRadius: radius, options: [])
        }
    }

    func clipped(to rect: CGRect, draw: () -> Void) {
        saveGState()
        clip(to: rect)
        draw()
        restoreGState()
    }

    func at(_ x: CGFloat, _ y: CGFloat, scaleX: CGFloat = 1, scaleY: CGFloat = 1, degrees: Double = 0, draw: (CGContext) -> Void) {
        saveGState()
        translateBy(x: x, y: y)
        rotate(by: degrees * .pi / 180)
        scaleBy(x: scaleX, y: scaleY)
        draw(self)
        restoreGState()
    }

    func drawFilling(_ image: CGImage, _ size: CGSize) {
        let scale = max(size.width / CGFloat(image.width), size.height / CGFloat(image.height))
        let drawn = CGSize(width: CGFloat(image.width) * scale, height: CGFloat(image.height) * scale)
        drawUpright(
            image,
            in: CGRect(x: (size.width - drawn.width) / 2, y: (size.height - drawn.height) / 2, width: drawn.width, height: drawn.height))
    }

    func drawUpright(_ image: CGImage, in rect: CGRect) {
        at(rect.minX, rect.maxY, scaleY: -1) { $0.draw(image, in: CGRect(origin: .zero, size: rect.size)) }
    }
}

extension CGGradient {
    fileprivate static func make(_ stops: [ColorStop]) -> CGGradient? {
        CGGradient(colorsSpace: Bitmap.colorSpace, colors: stops.map { $0.color.cgColor(alpha: $0.alpha) } as CFArray, locations: stops.map(\.location))
    }
}

extension GraphicsContext {
    mutating func fill(_ path: Path, _ color: ThemeColor, _ alpha: Double = 1) {
        fill(path, with: .color(color.color(alpha: alpha)))
    }

    mutating func stroke(_ path: Path, _ color: ThemeColor, _ alpha: Double = 1, width: CGFloat, cap: CGLineCap = .round, dash: [CGFloat] = []) {
        stroke(path, with: .color(color.color(alpha: alpha)), style: StrokeStyle(lineWidth: width, lineCap: cap, lineJoin: .round, dash: dash))
    }

    mutating func strokeRing(center: CGPoint, radius: CGFloat, _ color: ThemeColor, _ alpha: Double, width: CGFloat, fraction: Double = 1) {
        if fraction == 0 { return }
        let ring = abs(fraction) >= 1 ? Path.circle(center, radius) : Path.arc(center, radius, fraction: fraction)
        stroke(ring, color, alpha, width: width)
    }

    mutating func withTransform(_ change: (inout GraphicsContext) -> Void, draw: (inout GraphicsContext) -> Void) {
        let saved = transform
        change(&self)
        draw(&self)
        transform = saved
    }
}

extension Path {
    static func circle(_ center: CGPoint, _ radius: CGFloat) -> Path {
        Path(ellipseIn: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))
    }

    static func oval(_ cx: CGFloat, _ cy: CGFloat, _ rx: CGFloat, _ ry: CGFloat) -> Path {
        Path(ellipseIn: CGRect(x: cx - rx, y: cy - ry, width: rx * 2, height: ry * 2))
    }

    static func rect(_ left: CGFloat, _ top: CGFloat, _ right: CGFloat, _ bottom: CGFloat) -> Path {
        Path(CGRect(left, top, right, bottom))
    }

    static func segment(_ from: CGPoint, _ to: CGPoint) -> Path {
        Path {
            $0.move(to: from)
            $0.addLine(to: to)
        }
    }

    static func polygon(_ points: [CGPoint]) -> Path {
        Path {
            $0.addLines(points)
            $0.closeSubpath()
        }
    }

    static func arc(_ center: CGPoint, _ radius: CGFloat, fraction: Double) -> Path {
        Path {
            $0.addArc(
                center: center, radius: radius, startAngle: .degrees(-90), endAngle: .degrees(-90 + 360 * fraction),
                clockwise: fraction < 0)
        }
    }
}

extension CGRect {
    init(_ left: CGFloat, _ top: CGFloat, _ right: CGFloat, _ bottom: CGFloat) {
        self.init(x: left, y: top, width: right - left, height: bottom - top)
    }

    static func around(_ radius: CGFloat) -> CGRect { CGRect(-radius, -radius, radius, radius) }
}

extension PlayLayout {
    var surfaceSize: CGSize { CGSize(width: CGFloat(surfaceWidth), height: CGFloat(surfaceHeight)) }
    var leftEdge: CGFloat { CGFloat(left) }
    var topEdge: CGFloat { CGFloat(top) }
    var playWidth: CGFloat { CGFloat(width) }
    var playHeight: CGFloat { CGFloat(height) }

    func px(_ x: Double) -> CGFloat { CGFloat(screenX(x)) }
    func py(_ y: Double) -> CGFloat { CGFloat(screenY(y)) }
    func length(_ value: Double) -> CGFloat { CGFloat(size(value)) }
    func point(_ x: Double, _ y: Double) -> CGPoint { CGPoint(x: px(x), y: py(y)) }
}
