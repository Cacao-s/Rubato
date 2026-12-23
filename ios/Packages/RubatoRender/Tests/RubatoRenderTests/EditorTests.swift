import RubatoCore
import SwiftUI
import Testing

@testable import RubatoRender

@Suite(.timeLimit(.minutes(1)))
struct EditorClockTests {
    @Test func clockShowsTenthsOfASecond() {
        #expect(EditorRenderer.clock(0) == "0:00.0")
        #expect(EditorRenderer.clock(90_550) == "1:30.5")
    }

    @Test func leadInTimeBeforeTheSongStartGetsAMinusSign() {
        #expect(EditorRenderer.clock(-1_500) == "-0:01.5")
        #expect(EditorRenderer.clock(-61_000) == "-1:01.0")
        #expect(EditorRenderer.clock(-40) == "0:00.0")
    }

    @Test func theTimelineShowsSongTimeUpToTheRangeEnd() {
        #expect(EditorRenderer.position(19_000, 71_000) == "0:19.0 / 1:11.0")
        #expect(EditorRenderer.position(42_650, 71_000) == "0:42.6 / 1:11.0")
    }
}

@MainActor
@Suite(.serialized, .timeLimit(.minutes(2)))
struct EditorSnapshotTests {
    private func snapshot(_ theme: ThemeColors, _ device: Device, _ name: String?, _ scene: EditorScene) throws -> Pixels {
        let renderer = EditorRenderer(theme: theme, beatLabel: EditorFixtures.beatLabel)
        return try Snapshot.render(device, save: name.map { "editor-\($0)-\(theme.id)-\(device.name)" }) { context, layout in
            renderer.drawBackdrop(&context, layout: layout, sweep: scene.page.sweep)
            renderer.draw(&context, layout: layout, scene: scene)
        }
    }

    @Test func androidScreenshotPage() throws {
        _ = try snapshot(AppTheme.starTrail, .editorStore, "android", EditorFixtures.androidScreenshot())
    }

    @Test(arguments: AppTheme.all, [Device.editorPhone, .tablet])
    func representativePages(theme: ThemeColors, device: Device) throws {
        _ = try snapshot(theme, device, "page", EditorFixtures.androidScreenshot())
        _ = try snapshot(theme, device, "editing", EditorFixtures.editing())
    }

    @Test(arguments: AppTheme.all)
    func aRejectedNoteIsMarkedWhereItWouldHaveGone(theme: ThemeColors) throws {
        let device = Device.editorPhone
        let marked = EditorFixtures.editing()
        var plain = marked
        plain.reject = nil
        let note = try #require(marked.reject?.note)
        let before = try snapshot(theme, device, nil, plain)
        let after = try snapshot(theme, device, nil, marked)
        let half = Geometry.noteRadius * 1.2
        let x = Int((device.layout.px(note.x) + device.layout.length(half)) * device.scale)
        let y = device.layout.py(marked.page.sweep.yAt(note.t))
        let edge = (-10...10).map { Int((y + CGFloat($0)) * device.scale) }
        #expect(edge.contains { after.isClose(x, $0, to: theme.good, within: 20) })
        #expect(!edge.contains { before.isClose(x, $0, to: theme.good, within: 20) })
    }

    @Test func gridFollowsTheSnapDivision() throws {
        let device = Device.editorPhone
        var scene = EditorFixtures.androidScreenshot()
        let beats = scene.state.chart.timing.beats
        let quarter = beats[2] + (beats[3] - beats[2]) / 4
        func brightest() throws -> Double {
            let pixels = try snapshot(AppTheme.starTrail, device, nil, scene)
            let row = Int((device.layout.py(scene.page.sweep.yAt(quarter)) * device.scale).rounded())
            let left = Int(device.layout.px(0.78) * device.scale)
            return (0..<100).map { pixels.luminance(left + $0, row) }.max()!
        }
        scene.snap = .off
        let off = try brightest()
        scene.snap = .quarter
        #expect(try brightest() > off + 15)
    }
}

@MainActor
@Suite(.serialized, .timeLimit(.minutes(1)))
struct EditorTimelineTests {
    @Test func aTouchSeeksInsideTheRange() {
        #expect(EditorTimeline.time(at: 0.5, rangeStartMs: 14_000, rangeEndMs: 38_000) == 26_000)
        #expect(EditorTimeline.time(at: -0.2, rangeStartMs: 14_000, rangeEndMs: 38_000) == 14_000)
        #expect(EditorTimeline.time(at: 1.4, rangeStartMs: 14_000, rangeEndMs: 38_000) == 38_000)
    }

    @Test(arguments: AppTheme.all)
    func timelineShowsTheWaveformTheNotesAndTheTime(theme: ThemeColors) throws {
        let peaks = (0..<600).map { i -> Float in
            let phase = Float(i)
            return 0.55 + 0.35 * sin(phase * 0.7) * cos(phase * 0.13)
        }
        let times = (0..<50).map { i -> Int64 in 14_300 + Int64(i) * 470 }
        let timeline = EditorTimeline(
            rangeStartMs: 14_000, rangeEndMs: 38_000, noteTimes: times, waveform: peaks, timeMs: 26_000
        ) { _ in }
        let renderer = ImageRenderer(content: timeline.frame(width: 838, height: 56).environment(\.appTheme, theme))
        renderer.scale = 2
        let image = try #require(renderer.cgImage)
        try Snapshot.write(image, "timeline-\(theme.id)")
        let pixels = Pixels(image)
        #expect(pixels.isClose(838, 108, to: theme.accent))
        #expect(pixels.isClose(60, 108, to: theme.bgBottom))
    }
}
