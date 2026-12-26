import RubatoCore
import SwiftUI

/// Draws the play area for a theme. The backdrop only depends on the layout and the sweep; everything that moves is in ``draw(_:layout:scene:)``.
///
/// ```swift
/// let renderer = PlayRenderer(theme: AppTheme.starTrail, background: image, font: ThemeFont(url: url))
/// Canvas { context, _ in
///     renderer.drawBackdrop(&context, layout: layout, sweep: scene.game.sweep)
///     renderer.draw(&context, layout: layout, scene: scene)
/// }
/// ```
public final class PlayRenderer {
    public let theme: ThemeColors
    private let font: ThemeFont?
    private let background: CGImage?
    private let picture: PlayPicture?
    private(set) var prepared: PreparedPlay?

    /// `picture` replaces the background of the theme.
    public init(theme: ThemeColors, background: CGImage?, picture: PlayPicture? = nil, font: ThemeFont?) {
        self.theme = theme
        self.font = font
        self.background = background
        self.picture = picture
    }

    public func drawBackdrop(_ context: inout GraphicsContext, layout: PlayLayout, sweep: Sweep) {
        if let backdrop = backdrop(layout, sweep: sweep, scale: context.environment.displayScale) {
            context.draw(backdrop, in: CGRect(origin: .zero, size: layout.surfaceSize))
        }
    }

    func backdrop(_ layout: PlayLayout, sweep: Sweep, scale: CGFloat) -> Image? {
        BackdropCache.shared.image(theme, layout: layout, sweep: sweep, art: background, picture: picture, scale: scale)
            .map { Image(decorative: $0, scale: scale) }
    }

    public func draw(_ context: inout GraphicsContext, layout: PlayLayout, scene: PlayScene) {
        PlayPainter(prepared: prepare(layout, scene.game, scale: context.environment.displayScale), theme: theme, scene: scene, now: scene.displayMs).draw(&context)
    }

    private func prepare(_ layout: PlayLayout, _ game: PlayGame, scale: CGFloat) -> PreparedPlay {
        if let prepared, prepared.layout == layout, prepared.game === game, prepared.sprites.scale == scale { return prepared }
        let next = PreparedPlay(layout: layout, game: game, theme: theme, font: font, scale: scale)
        prepared = next
        return next
    }
}

final class PreparedPlay {
    let layout: PlayLayout
    let game: PlayGame
    let sprites: NoteSprites
    let hud: HudText
    let labels = LabelCache()
    let lines: [Int: LineShape]

    init(layout: PlayLayout, game: PlayGame, theme: ThemeColors, font: ThemeFont?, scale: CGFloat) {
        self.layout = layout
        self.game = game
        sprites = NoteSprites(art: theme.makeArt(layout), layout: layout, scale: scale)
        sprites.prepare(theme)
        hud = HudText(layout: layout, theme: theme, font: font, scale: scale)
        var lines: [Int: LineShape] = [:]
        for (index, note) in game.notes.enumerated() {
            if case .line(let line) = note { lines[index] = LineShape(line, sweep: game.sweep, layout: layout) }
        }
        self.lines = lines
    }
}

private struct PlayPainter {
    private static let appearFadeMs = 150.0
    private static let missFadeMs = 200.0
    private static let burstMs = 350.0
    private static let textMs = 500.0
    private static let warmUpMs = 500.0

    let prepared: PreparedPlay
    let theme: ThemeColors
    let scene: PlayScene
    let now: Double
    var warming: NoteState?

    private var layout: PlayLayout { prepared.layout }
    private var game: PlayGame { prepared.game }
    private var sprites: NoteSprites { prepared.sprites }
    private var art: any NoteArt { sprites.art }

    func draw(_ context: inout GraphicsContext) {
        drawProgress(&context)
        art.drawJudgeLine(&context, sprites, layout: layout, y: layout.py(game.sweep.yAt(now)))

        let windowStart = now - Double(game.maxSpanMs) - game.judgeConfig.goodMs - 300
        let windowEnd = now + game.tPre.passes * game.sweep.passMs + 50
        let low = game.sortedTimes.partitionPoint { Double($0) < windowStart }
        let high = game.sortedTimes.partitionPoint { Double($0) <= windowEnd }
        for k in low..<high { drawBody(&context, game.order[k]) }
        for k in (low..<high).reversed() { drawHead(&context, game.order[k]) }

        if now < game.leadStartMs + Self.warmUpMs { warmUp(context) }
        for effect in scene.frame.effects { drawEffect(&context, effect) }
        drawCountdown(&context)
        drawHud(&context)
    }

    private func drawProgress(_ context: inout GraphicsContext) {
        let progress = ((now - Double(game.rangeStartMs)) / Double(game.rangeEndMs - game.rangeStartMs)).clamped(0, 1)
        let y = layout.topEdge + layout.length(0.006)
        let start = CGPoint(x: layout.leftEdge, y: y)
        let width = layout.length(0.006)
        context.stroke(.segment(start, CGPoint(x: layout.leftEdge + layout.playWidth, y: y)), theme.subtle, 0.25, width: width)
        if progress > 0 {
            context.stroke(.segment(start, CGPoint(x: layout.leftEdge + layout.playWidth * progress, y: y)), theme.accent, 0.8, width: width)
        }
    }

    private func fadeIn(_ note: Note) -> Double {
        ((now - note.appearMs(game.sweep, tPre: game.tPre)) / Self.appearFadeMs).clamped(0, 1)
    }

    private func passAlpha(_ note: Note) -> Double {
        note.isInCurrentPass(game.sweep, nowMs: now) ? 1 : AppTheme.nextPassAlpha
    }

    private func isLate(_ note: Note) -> Bool {
        now > Double(note.t) + game.judgeConfig.goodMs
    }

    private func drawBody(_ context: inout GraphicsContext, _ index: Int) {
        let note = game.notes[index]
        guard let state = warming ?? scene.frame.states[index], state != .done else { return }
        let alpha = state == .active ? 1 : passAlpha(note)
        let fade = state == .active ? 1 : fadeIn(note)
        if fade <= 0 { return }
        let late = state == .pending && isLate(note)
        let color = late ? theme.miss : theme.noteColor(note.kind)
        switch note {
        case .tap: return
        case .hold(let hold):
            let consumed = state == .active ? now - Double(hold.t) : 0
            HoldBar(hold, sweep: game.sweep, consumedMs: consumed)?
                .draw(&context, sprites, x: hold.x, layout: layout, theme: theme, color: color, alpha: alpha, fade: fade, tinted: late)
        case .line:
            guard let shape = prepared.lines[index] else { return }
            art.drawLineBody(&context, sprites, shape, layout: layout, color: color, alpha: alpha, fade: fade)
        }
    }

    private func drawHead(_ context: inout GraphicsContext, _ index: Int) {
        let note = game.notes[index]
        guard let state = warming ?? scene.frame.states[index], state != .done else { return }
        let radius = layout.length(Geometry.noteRadius)
        let center = layout.point(note.x, note.headY(game.sweep))
        if state == .active {
            switch note {
            case .tap: return
            case .hold(let hold):
                context.draw(sprites.head(.hold, facingRight: true, color: theme.hold, alpha: 1), at: center, still: true)
                let remaining = (1 - (now - Double(hold.t)) / Double(hold.durationMs)).clamped(0, 1)
                context.strokeRing(center: center, radius: radius * 1.08, theme.hud, 1, width: layout.length(0.012), fraction: -remaining)
            case .line(let line): drawFollower(&context, line)
            }
            return
        }
        let fade = fadeIn(note)
        if fade <= 0 { return }
        let alpha = passAlpha(note)
        let late = isLate(note)
        let color = late ? theme.miss : theme.noteColor(note.kind)
        let grown = 0.6 + 0.4 * fade
        let head = sprites.head(
            note.kind, facingRight: prepared.lines[index]?.headFacesRight ?? true, color: color, alpha: alpha * (late ? 0.6 : 1), tinted: late,
            track: !late && art.showsRingTrack)
        context.draw(head, at: center, scale: grown, alpha: fade, still: true)
        if late { return }
        let progress = note.approachProgress(game.sweep, nowMs: now, tPre: game.tPre)
        context.strokeRing(center: center, radius: radius * grown * 1.08, color, alpha * fade, width: layout.length(0.010), fraction: progress)
    }

    private func drawFollower(_ context: inout GraphicsContext, _ line: LineNote) {
        var fromX = line.x
        var fromMs = Double(line.t)
        var x = line.x
        for point in line.points {
            if now <= Double(point.t) {
                x = fromX + (point.x - fromX) * ((now - fromMs) / (Double(point.t) - fromMs)).clamped(0, 1)
                break
            }
            fromX = point.x
            fromMs = Double(point.t)
            x = point.x
        }
        let end = Double(line.points.last?.t ?? line.t)
        let center = layout.point(x, game.sweep.yAt(now.clamped(Double(line.t), end)))
        let nextX = line.points.first { now <= Double($0.t) }.map { layout.px($0.x) } ?? center.x
        context.draw(sprites.follower(facingRight: nextX >= center.x, color: theme.line), at: center)
    }

    private func drawEffect(_ context: inout GraphicsContext, _ effect: PlayGame.Effect) {
        let age = max(now - effect.bornMs, 0)
        let center = layout.point(effect.x, effect.y)
        if effect.fadeRadius > 0 && age < Self.missFadeMs {
            context.fill(.circle(center, layout.length(effect.fadeRadius)), theme.miss, 0.7 * (1 - age / Self.missFadeMs))
        }
        if effect.burst && age < Self.burstMs {
            art.drawBurst(&context, sprites, at: center, layout: layout, progress: age / Self.burstMs, grade: effect.grade)
        }
        guard effect.showText, age < Self.textMs else { return }
        let p = age / Self.textMs
        let size = prepared.hud.gradeHeight
        let x = center.x.clamped(layout.leftEdge + size * 2.5, layout.leftEdge + layout.playWidth - size * 2.5)
        let y = max(
            center.y - layout.length(Geometry.noteRadius) * 1.35 - layout.length(0.02) * p,
            layout.topEdge + layout.length(Geometry.topBand) + size)
        context.draw(prepared.hud.grade(effect.grade), at: CGPoint(x: x, y: y), alpha: p < 0.7 ? 1 : (1 - p) / 0.3)
    }

    /// Draws everything a game shows, too faint to see, so its shaders are ready before the first note.
    private func warmUp(_ context: GraphicsContext) {
        var faint = context
        faint.opacity = 0.01
        for kind in NoteKind.allCases {
            guard let index = game.order.first(where: { game.notes[$0].kind == kind }) else { continue }
            for state in [NoteState.pending, .active] {
                let start = Double(game.notes[index].t)
                let painter = PlayPainter(prepared: prepared, theme: theme, scene: scene, now: state == .active ? start + 30 : start - 30, warming: state)
                painter.drawBody(&faint, index)
                painter.drawHead(&faint, index)
            }
        }
        for (index, grade) in Grade.allCases.enumerated() {
            for age in [0, Self.missFadeMs / 2] {
                drawEffect(
                    &faint,
                    PlayGame.Effect(
                        noteIndex: 0, x: 0.2 * Double(index + 1), y: 0.5, grade: grade, bornMs: now - age, showText: true, burst: true,
                        fadeRadius: Geometry.noteRadius))
            }
        }
        drawCombo(&faint, 2)
    }

    private func drawCountdown(_ context: inout GraphicsContext) {
        let n = ResumeRule.countdownAt(nowMs: now, resumeEndMs: scene.frame.countdownEndMs, beatMs: game.beatMs)
        if n <= 0 { return }
        let middle = CGPoint(
            x: layout.leftEdge + layout.playWidth / 2, y: layout.topEdge + layout.playHeight * 0.5 + prepared.hud.countdownHeight * 0.35)
        context.draw(prepared.hud.countdown(n), at: middle, alpha: 0.9, still: true)
    }

    private func drawCombo(_ context: inout GraphicsContext, _ value: Int) {
        let centerX = layout.leftEdge + layout.playWidth / 2
        context.draw(prepared.hud.combo(value), at: CGPoint(x: centerX, y: layout.topEdge + layout.length(0.068)), still: true)
        context.draw(prepared.hud.comboCaption, at: CGPoint(x: centerX, y: layout.topEdge + layout.length(0.103)), still: true)
    }

    private func drawHud(_ context: inout GraphicsContext) {
        let hud = prepared.hud
        let top = layout.topEdge
        if scene.frame.combo >= 2 { drawCombo(&context, scene.frame.combo) }
        let right = layout.leftEdge + layout.playWidth - layout.length(0.04)
        if let trialLabel = scene.trialLabel {
            prepared.labels.draw(
                &context, trialLabel, size: layout.length(0.042), at: CGPoint(x: right, y: top + layout.length(0.071)), alignedRight: true, color: theme.hud)
        } else {
            hud.drawScore(&context, scene.frame.score, right: right, baseline: top + layout.length(0.075))
        }
        let labelSize = layout.length(0.032)
        let baseline = top + layout.length(0.955)
        if scene.silent {
            prepared.labels.draw(
                &context, scene.silentLabel, size: labelSize, at: CGPoint(x: layout.leftEdge + layout.length(0.04), y: baseline), color: theme.subtle)
        }
        prepared.labels.draw(
            &context, scene.difficultyLabel, size: labelSize, at: CGPoint(x: right, y: baseline), alignedRight: true, color: theme.subtle)
    }
}

extension Array {
    func partitionPoint(_ isBefore: (Element) -> Bool) -> Int {
        var low = 0
        var high = count
        while low < high {
            let mid = (low + high) / 2
            if isBefore(self[mid]) { low = mid + 1 } else { high = mid }
        }
        return low
    }
}
