import RubatoCore
import RubatoEditing

@testable import RubatoRender

enum EditorFixtures {
    static let period: Int64 = 1805
    static let pageStart: Int64 = 13_180

    private static func time(_ pass: Double) -> Int64 { pageStart + (pass * Double(period)).roundToLong() }

    private static func tap(_ x: Double, _ pass: Double) -> Note { .tap(TapNote(t: time(pass), x: x)) }

    static func beatLabel(_ n: Int) -> String { "第 \(n) 拍" }

    /// The page in store/screenshots/zh-TW/phone/05-editor.png.
    static func androidScreenshot() -> EditorScene {
        scene(androidNotes, rangeStartMs: 14_000, snap: .half)
    }

    private static let androidNotes: [Note] = [
        tap(0.4994, 0.623), tap(0.25, 0.749),
        .hold(HoldNote(t: time(0.81), x: 0.15, durationMs: 900)),
        tap(0.90, 1.002), tap(0.70, 1.128), tap(0.65, 1.254), tap(0.40, 1.377), tap(0.549, 1.497),
        tap(0.30, 1.623), tap(0.10, 1.7517), tap(0.15, 1.8776),
    ]

    private static func scene(_ notes: [Note], rangeStartMs: Int64, snap: SnapDivision) -> EditorScene {
        let chart = Chart(
            geometryVersion: Geometry.version,
            timing: Timing(bpm: 133, variable: false, beats: (0..<16).map { 14_981 + (Int64($0) - 4) * 451 }, bars: [0, 4, 8, 12]),
            sweep: Sweep(periodMs: period, originMs: pageStart, yTop: Geometry.yTop, yBot: Geometry.yBot, firstDir: .up),
            density: Density(value: 1, base: notes.count), analyzed: [], notes: notes)
        var scene = EditorScene(
            state: EditState(chart, rangeStartMs, 38_000), page: PassPage.at(chart.sweep, pageStart), snap: snap, timeMs: 13_970)
        scene.header = "第 1 趟  0:14.0～0:14.9   往上掃 ▲"
        return scene
    }

    /// Every mark the editor can put on top of a page: all three kinds, a rejected note with its blocker, a gesture preview and a notice.
    static func editing() -> EditorScene {
        let line = Note.line(LineNote(t: time(0.20), x: 0.62, points: [LinePoint(t: time(0.36), x: 0.74), LinePoint(t: time(0.50), x: 0.68)]))
        let nextLine = Note.line(LineNote(t: time(1.1), x: 0.8, points: [LinePoint(t: time(1.3), x: 0.86)]))
        var scene = scene((androidNotes + [line, nextLine]).stableSorted { $0.t }, rangeStartMs: 13_000, snap: .quarter)
        scene.reject = EditorScene.Reject(note: tap(0.29, 0.70), blockers: [tap(0.25, 0.749)])
        scene.gesturePreview = .hold(HoldNote(t: time(0.25), x: 0.35, durationMs: 420))
        scene.notice = "和旁邊的點疊太多，沒有加上"
        return scene
    }
}
