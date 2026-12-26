import Foundation
import RubatoCore
import RubatoEditing
import SwiftUI

/// Draws the editor's play area: the same 16:9 area, geometry and colors as the game, one sweep pass per page.
///
/// ```swift
/// let renderer = EditorRenderer(theme: theme) { "第 \($0) 拍" }
/// Canvas { context, _ in
///     renderer.drawBackdrop(&context, layout: layout, sweep: scene.page.sweep)
///     renderer.draw(&context, layout: layout, scene: scene)
/// }
/// ```
public final class EditorRenderer {
    private static let minBeatLabelSize: CGFloat = 11

    public let theme: ThemeColors
    private let beatLabel: (Int) -> String
    private let labels = LabelCache()
    private var beatNames: [Int: String] = [:]
    private var prepared: (layout: PlayLayout, sprites: NoteSprites)?

    public init(theme: ThemeColors, beatLabel: @escaping (Int) -> String) {
        self.theme = theme
        self.beatLabel = beatLabel
    }

    public static func clock(_ ms: Int64) -> String {
        let tenths = abs(ms) / 100
        let sign = ms < 0 && tenths > 0 ? "-" : ""
        return String(format: "%@%d:%02d.%d", sign, Int(tenths / 600), Int(tenths / 10 % 60), Int(tenths % 10))
    }

    public static func position(_ timeMs: Int64, _ rangeEndMs: Int64) -> String {
        "\(clock(timeMs)) / \(clock(rangeEndMs))"
    }

    public func drawBackdrop(_ context: inout GraphicsContext, layout: PlayLayout, sweep: Sweep) {
        let scale = context.environment.displayScale
        if let backdrop = BackdropCache.shared.image(theme, layout: layout, sweep: sweep, art: nil, picture: nil, scale: scale) {
            context.draw(Image(decorative: backdrop, scale: scale), in: CGRect(origin: .zero, size: layout.surfaceSize))
        }
        let top = layout.py(sweep.yTop)
        let bottom = layout.py(sweep.yBot)
        for x in [Geometry.xMin, Geometry.xMax].map(layout.px) {
            context.stroke(
                .segment(CGPoint(x: x, y: top), CGPoint(x: x, y: bottom)), theme.subtle, 0.35, width: layout.length(0.003),
                dash: [layout.length(0.02), layout.length(0.015)])
        }
        drawPauseMark(&context, layout)
    }

    public func draw(_ context: inout GraphicsContext, layout: PlayLayout, scene: EditorScene) {
        let sprites = sprites(layout, scale: context.environment.displayScale)
        drawGrid(&context, layout, scene)

        let sweep = scene.page.sweep
        let nextPage = PassPage(sweep, scene.page.passIndex + 1)
        let notes = NotePainter(sprites: sprites, theme: theme, layout: layout, sweep: sweep)
        let here = scene.state.playable.filter { scene.page.contains($0.t) }
        let next = scene.state.playable.filter { nextPage.contains($0.t) }
        for note in next { notes.drawBody(&context, note, AppTheme.nextPassAlpha) }
        for note in next { notes.drawHead(&context, note, AppTheme.nextPassAlpha) }
        for note in here { notes.drawBody(&context, note) }
        for note in here.reversed() { notes.drawHead(&context, note) }

        sprites.art.drawJudgeLine(&context, sprites, layout: layout, y: layout.py(sweep.yAt(scene.timeMs)))
        if let reject = scene.reject { drawReject(&context, layout, notes, reject, scene.page) }
        if let preview = scene.gesturePreview {
            notes.drawBody(&context, preview, 0.75, tint: theme.hud)
            notes.drawHead(&context, preview, 0.75, tint: theme.hud)
        }
        labels.draw(
            &context, scene.header, size: layout.length(0.045), at: layout.point(Geometry.pauseRight + 0.01, 0.08), color: theme.hud)
        if let notice = scene.notice { drawNotice(&context, layout, notice) }
    }

    private func sprites(_ layout: PlayLayout, scale: CGFloat) -> NoteSprites {
        if let prepared, prepared.layout == layout, prepared.sprites.scale == scale { return prepared.sprites }
        let sprites = NoteSprites(art: theme.makeArt(layout), layout: layout, scale: scale)
        prepared = (layout, sprites)
        return sprites
    }

    private func drawPauseMark(_ context: inout GraphicsContext, _ layout: PlayLayout) {
        let center = layout.point(Geometry.pauseRight / 2, Geometry.pauseBottom / 2)
        let width = layout.length(0.013)
        let height = layout.length(0.046)
        for side in [-1.0, 1.0] {
            let bar = CGRect(x: center.x + side * width - width / 2, y: center.y - height / 2, width: width, height: height)
            context.fill(Path(roundedRect: bar, cornerRadius: width / 3, style: .circular), theme.subtle, 0.45)
        }
    }

    private func drawGrid(_ context: inout GraphicsContext, _ layout: PlayLayout, _ scene: EditorScene) {
        let beats = scene.state.chart.timing.beats
        guard beats.count >= 2 else { return }
        let bars = scene.state.chart.timing.bars
        let sweep = scene.page.sweep
        let page = scene.page.startMs...scene.page.endMs
        let division = scene.snap.division
        let left = layout.px(0)
        let right = layout.px(1)
        let first = beats.partitionPoint { $0 < page.lowerBound - max(beats[1] - beats[0], 1) }
        for i in first..<beats.count {
            if beats[i] > page.upperBound { break }
            if page.contains(beats[i]) {
                let bar = bars.partitionPoint { $0 <= i } - 1
                let head = bar >= 0 ? bars[bar] : 0
                let isBarHead = bar >= 0 && head == i
                let y = layout.py(sweep.yAt(beats[i]))
                context.stroke(
                    .segment(CGPoint(x: left, y: y), CGPoint(x: right, y: y)), theme.subtle, isBarHead ? 0.75 : 0.4,
                    width: layout.length(isBarHead ? 0.006 : 0.003))
                drawBeatLabel(&context, layout, i - head + 1, CGPoint(x: right - layout.length(0.02), y: y - layout.length(0.01)))
            }
            guard division > 1, i + 1 < beats.count else { continue }
            for k in 1..<division {
                let sub = beats[i] + (beats[i + 1] - beats[i]) * Int64(k) / Int64(division)
                guard page.contains(sub) else { continue }
                let y = layout.py(sweep.yAt(sub))
                context.stroke(
                    .segment(CGPoint(x: left, y: y), CGPoint(x: right, y: y)), theme.subtle, 0.28, width: layout.length(0.0022),
                    dash: [layout.length(0.012), layout.length(0.012)])
            }
        }
    }

    private func drawBeatLabel(_ context: inout GraphicsContext, _ layout: PlayLayout, _ beat: Int, _ at: CGPoint) {
        let name = beatNames[beat] ?? beatLabel(beat)
        beatNames[beat] = name
        let size = max(layout.length(0.04), Self.minBeatLabelSize)
        if theme.art == .firstSnow {
            let label = labels.label(name, size: size, color: theme.subtle, alpha: 0.8, scale: context.environment.displayScale)
            let pad = size * 0.2
            let plate = CGRect(x: at.x - label.width - pad, y: at.y - label.ascent - pad / 2, width: label.width + pad * 2, height: label.ascent + pad)
            context.fill(Path(roundedRect: plate, cornerRadius: pad, style: .circular), theme.bgTop)
        }
        labels.draw(&context, name, size: size, at: at, alignedRight: true, color: theme.subtle, alpha: 0.8)
    }

    private func drawReject(
        _ context: inout GraphicsContext, _ layout: PlayLayout, _ notes: NotePainter, _ reject: EditorScene.Reject, _ page: PassPage
    ) {
        let red = theme.good
        let width = layout.length(0.007)
        for blocker in reject.blockers where page.contains(blocker.t) {
            notes.drawBody(&context, blocker, 0.9, tint: red)
            notes.drawHead(&context, blocker, 0.9, tint: red)
            context.stroke(.circle(notes.center(blocker), layout.length(Geometry.noteRadius * 1.35)), red, width: width)
        }
        let note = reject.note
        guard page.contains(note.t) else { return }
        if case .line = note { notes.drawBody(&context, note, 0.9, tint: red) }
        let center = notes.center(note)
        let half = layout.length(Geometry.noteRadius * 1.2)
        let dash = [layout.length(0.016), layout.length(0.012)]
        context.stroke(.rect(center.x - half, center.y - half, center.x + half, center.y + half), red, width: width, dash: dash)
        if case .hold(let hold) = note, let bar = HoldBar(hold, sweep: notes.sweep) {
            context.stroke(.segment(center, CGPoint(x: center.x, y: layout.py(bar.end))), red, width: width, dash: dash)
        }
    }

    private func drawNotice(_ context: inout GraphicsContext, _ layout: PlayLayout, _ message: String) {
        let size = layout.length(0.042)
        let width = labels.label(message, size: size, color: theme.hud, scale: context.environment.displayScale).width + layout.length(0.06)
        let height = layout.length(0.085)
        let plate = CGRect(x: layout.leftEdge + (layout.playWidth - width) / 2, y: layout.py(0.9), width: width, height: height)
        let outline = Path(roundedRect: plate, cornerRadius: height / 4, style: .circular)
        context.fill(outline, theme.bgTop, 0.92)
        context.stroke(outline, theme.subtle, 0.8, width: layout.length(0.003))
        labels.draw(&context, message, size: size, at: CGPoint(x: plate.minX + layout.length(0.03), y: plate.minY + height * 0.66), color: theme.hud)
    }
}

private struct NotePainter {
    let sprites: NoteSprites
    let theme: ThemeColors
    let layout: PlayLayout
    let sweep: Sweep

    func center(_ note: Note) -> CGPoint { layout.point(note.x, sweep.yAt(note.t)) }

    func drawBody(_ context: inout GraphicsContext, _ note: Note, _ alpha: Double = 1, tint: ThemeColor? = nil) {
        let color = tint ?? theme.noteColor(note.kind)
        switch note {
        case .tap: return
        case .hold(let hold):
            HoldBar(hold, sweep: sweep)?
                .draw(&context, sprites, x: hold.x, layout: layout, theme: theme, color: color, alpha: alpha, tinted: false)
        case .line(let line):
            sprites.art.drawLineBody(
                &context, sprites, LineShape(line, sweep: sweep, layout: layout), layout: layout, color: color, alpha: alpha, fade: 1)
        }
    }

    func drawHead(_ context: inout GraphicsContext, _ note: Note, _ alpha: Double = 1, tint: ThemeColor? = nil) {
        var facingRight = true
        if case .line(let line) = note { facingRight = (line.points.first?.x ?? line.x) >= line.x }
        let head = sprites.head(note.kind, facingRight: facingRight, color: tint ?? theme.noteColor(note.kind), alpha: alpha)
        context.draw(head, at: center(note), still: true)
    }
}
