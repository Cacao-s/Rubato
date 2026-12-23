import RubatoCore
import RubatoRender
import SwiftUI

struct NoteSamplePainter {
    let theme: ThemeColors
    let radius: CGFloat

    func judgeLine(_ context: inout GraphicsContext, y: CGFloat, width: CGFloat) {
        context.fill(Path(CGRect(x: 0, y: y - radius * 0.9, width: width, height: radius * 1.8)), with: .color(theme.judgeLine.color(alpha: 0.18)))
        context.fill(Path(CGRect(x: 0, y: y - radius * 0.14, width: width, height: radius * 0.28)), with: .color(theme.judgeLine.color))
    }

    func tap(_ context: inout GraphicsContext, at point: CGPoint) {
        if theme.art == .firstSnow {
            SnowArt(pixelsPerUnit: unit).drawTap(&context, x: point.x, y: point.y, scale: unit, color: theme.tap, alpha: 1)
        } else {
            star(&context, at: point, color: theme.tap)
        }
    }

    func hold(_ context: inout GraphicsContext, at point: CGPoint, length: CGFloat) {
        if theme.art == .firstSnow {
            let art = SnowArt(pixelsPerUnit: unit)
            art.drawHoldBar(&context, cx: point.x, width: radius * 1.15, headY: point.y, tailY: point.y + length, color: theme.hold, alpha: 1)
            art.drawHoldHead(&context, x: point.x, y: point.y, scale: unit, color: theme.hold, alpha: 1)
            return
        }
        let half = radius * 0.55
        context.fill(Path(CGRect(x: point.x - half, y: point.y, width: half * 2, height: length)), with: .color(theme.hold.color(alpha: 0.55)))
        context.fill(Path(CGRect(x: point.x - half * 0.3, y: point.y, width: half * 0.6, height: length)), with: .color(theme.hold.color))
        star(&context, at: point, color: theme.hold)
    }

    func line(_ context: inout GraphicsContext, through points: [CGPoint]) {
        guard let head = points.first else { return }
        let snow = theme.art == .firstSnow
        let art = SnowArt(pixelsPerUnit: unit)
        for (from, to) in zip(points, points.dropFirst()) {
            var segment = Path()
            segment.move(to: from)
            segment.addLine(to: to)
            if snow {
                art.drawLineSegment(&context, segment, color: theme.line, alpha: 1)
            } else {
                context.stroke(segment, with: .color(theme.line.color(alpha: 0.55)), style: StrokeStyle(lineWidth: radius * 1.1, lineCap: .round))
                context.stroke(segment, with: .color(theme.line.color), style: StrokeStyle(lineWidth: radius * 0.3, lineCap: .round))
            }
        }
        for point in points.dropFirst() {
            if snow {
                art.drawSparrow(&context, x: point.x, y: point.y - 8 * unit, scale: unit * 0.42, facingRight: true, color: theme.line, alpha: 1)
            } else {
                context.fill(circle(point, radius * 0.4), with: .color(theme.line.color))
            }
        }
        if snow {
            art.drawSparrow(&context, x: head.x + 2 * unit, y: head.y + 4 * unit, scale: unit * 0.82, facingRight: true, color: theme.line, alpha: 1)
        } else {
            star(&context, at: head, color: theme.line)
        }
    }

    private var unit: CGFloat { radius / SnowArt.noteUnits }

    private func star(_ context: inout GraphicsContext, at point: CGPoint, color: ThemeColor) {
        context.fill(circle(point, radius * 1.15), with: .color(color.color(alpha: 0.3)))
        context.fill(circle(point, radius * 0.78), with: .color(color.color))
        context.fill(circle(point, radius * 0.28), with: .color(.white))
    }

    private func circle(_ center: CGPoint, _ radius: CGFloat) -> Path {
        Path(ellipseIn: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))
    }
}
