import RubatoCore

@testable import RubatoRender

enum PlayFixtures {
    static let period: Int64 = 1805
    static let passStart: Int64 = 19_861
    static let rangeStart: Int64 = 14_000
    static let rangeEnd: Int64 = 38_000

    static func chart(_ notes: [Note], bpm: Double = 133) -> Chart {
        Chart(
            geometryVersion: Geometry.version,
            timing: Timing(bpm: bpm, variable: false, beats: [], bars: []),
            sweep: Sweep(periodMs: period, originMs: passStart, yTop: Geometry.yTop, yBot: Geometry.yBot, firstDir: .up),
            density: Density(value: 1, base: notes.count),
            analyzed: [], notes: notes)
    }

    static func time(_ pass: Double) -> Int64 { passStart + (pass * Double(period)).roundToLong() }

    static func scene(_ notes: [Note], at pass: Double, silent: Bool = false) -> PlayScene {
        let game = PlayGame(
            chart: chart(notes.stableSorted { $0.t }), rangeStartMs: rangeStart, rangeEndMs: rangeEnd,
            judgeConfig: JudgeConfig(), tPre: .onePass, compensationMs: 0)
        let scene = PlayScene(game: game, silent: silent)
        scene.difficultyLabel = "難度 38"
        scene.silentLabel = "（無聲）"
        scene.displayMs = Double(time(pass))
        game.start()
        return scene
    }

    static func tap(_ x: Double, _ pass: Double) -> Note { .tap(TapNote(t: time(pass), x: x)) }

    static func hold(_ x: Double, _ pass: Double, length: Double) -> Note {
        .hold(HoldNote(t: time(pass), x: x, durationMs: (length * Double(period)).roundToLong()))
    }

    static func line(_ x: Double, _ pass: Double, _ points: [(Double, Double)]) -> Note {
        .line(LineNote(t: time(pass), x: x, points: points.map { LinePoint(t: time($0.1), x: $0.0) }))
    }

    /// The moment captured in store/screenshots/zh-TW/phone/01-play-star-trail.png and 02-play-first-snow.png.
    static func androidScreenshot(at pass: Double) -> PlayScene {
        let scene = scene(
            [
                tap(0.25, 0.005), tap(0.10, 0.122), tap(0.15, 0.2487), hold(0.35, 0.312, length: 0.2925), tap(0.5, 0.3757),
                tap(0.7, 0.5026), tap(0.8, 0.628), line(0.9, 0.628, [(0.87, 0.730), (0.81, 0.878)]), tap(0.9, 0.878),
                tap(0.6, 1.0026), tap(0.25, 1.1257), hold(0.35, 1.1257, length: 0.29),
            ], at: pass)
        let cues = PlayGame.HitCount()
        for (index, note) in scene.game.notes.prefix(2).enumerated() {
            let at = Double(note.t) + 37
            scene.game.onTouch([
                TouchEvent(timeMs: at, pointerId: index, action: .down, x: note.x, y: note.headY(scene.game.sweep)),
                TouchEvent(timeMs: at + 1, pointerId: index, action: .up, x: note.x, y: note.headY(scene.game.sweep)),
            ], cues: cues)
        }
        settle(scene)
        scene.frame.score = 225_000
        scene.frame.combo = 6
        return scene
    }

    static func settle(_ scene: PlayScene) {
        scene.game.advance({ scene.displayMs }, cues: PlayGame.HitCount())
        scene.game.snapshot(scene.frame, displayMs: scene.displayMs)
    }

    /// Hold pressed, line being followed, the next pass faded in and one of each grade on screen.
    static func active() -> PlayScene {
        let notes = [
            tap(0.10, 0.36), tap(0.22, 0.41), tap(0.86, 0.44), tap(0.95, 0.22),
            hold(0.35, 0.30, length: 0.55), line(0.55, 0.36, [(0.62, 0.48), (0.58, 0.60), (0.70, 0.74)]),
            tap(0.80, 0.62), hold(0.90, 0.70, length: 0.6), tap(0.46, 0.8), tap(0.2, 1.2), line(0.6, 1.1, [(0.68, 1.22), (0.75, 1.34)]),
        ]
        let scene = scene(notes, at: 0.52, silent: true)
        let sweep = scene.game.sweep
        let presses: [(Double, Double, Double)] = [(0.35, 0.30, 5), (0.10, 0.36, 10), (0.55, 0.36, 20), (0.22, 0.41, 80), (0.86, 0.44, 130)]
        let touches = presses.enumerated().flatMap { id, press -> [TouchEvent] in
            let t = Double(time(press.1))
            let down = TouchEvent(timeMs: t + press.2, pointerId: id, action: .down, x: press.0, y: sweep.yAt(t))
            let isLine = press.0 == 0.55
            let isHold = press.0 == 0.35
            if isHold { return [down] }
            if isLine {
                return [down] + (0...30).map { step in
                    let at = t + 25 + Double(step) * 8
                    return TouchEvent(timeMs: at, pointerId: id, action: .move, x: 0.55 + 0.07 * min(1, Double(step) / 26), y: sweep.yAt(at))
                }
            }
            return [down, TouchEvent(timeMs: t + press.2 + 1, pointerId: id, action: .up, x: press.0, y: down.y)]
        }.sorted { $0.timeMs < $1.timeMs }
        scene.game.onTouch(touches, cues: PlayGame.HitCount())
        settle(scene)
        return scene
    }

    static func miss() -> PlayScene {
        let scene = scene(
            [tap(0.3, 0.30), hold(0.5, 0.28, length: 0.4), line(0.7, 0.29, [(0.78, 0.40), (0.72, 0.52)]), tap(0.9, 0.42), tap(0.15, 0.46)],
            at: 0.41)
        settle(scene)
        return scene
    }

    static func late() -> PlayScene {
        let scene = scene(
            [tap(0.3, 0.30), hold(0.5, 0.28, length: 0.4), line(0.7, 0.29, [(0.78, 0.40), (0.72, 0.52)]), tap(0.9, 0.42)], at: 0.39)
        scene.game.snapshot(scene.frame, displayMs: scene.displayMs)
        return scene
    }

    static func countdown() -> PlayScene {
        let scene = androidScreenshot(at: 0.1944)
        scene.frame.effects = []
        scene.frame.countdownEndMs = scene.displayMs + 2.4 * scene.game.beatMs
        scene.frame.combo = 0
        return scene
    }
}
