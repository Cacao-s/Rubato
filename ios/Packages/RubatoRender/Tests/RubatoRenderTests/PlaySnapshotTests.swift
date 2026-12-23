import RubatoCore
import SwiftUI
import Testing

@testable import RubatoRender

@MainActor
@Suite(.serialized, .timeLimit(.minutes(2)))
struct PlaySnapshotTests {
    private func snapshot(_ theme: ThemeColors, _ device: Device, _ name: String, _ scene: PlayScene) throws -> Pixels {
        let renderer = PlayRenderer(theme: theme, background: Assets.background(theme), font: Assets.font(theme))
        return try Snapshot.render(device, save: "play-\(name)-\(theme.id)-\(device.name)") { context, layout in
            renderer.drawBackdrop(&context, layout: layout, sweep: scene.game.sweep)
            renderer.draw(&context, layout: layout, scene: scene)
        }
    }

    @Test(arguments: zip(AppTheme.all, [0.1944, 0.2109]))
    func androidScreenshotMoment(theme: ThemeColors, pass: Double) throws {
        _ = try snapshot(theme, .store, "android", PlayFixtures.androidScreenshot(at: pass))
    }

    @Test(arguments: AppTheme.all, [Device.phone, .tablet])
    func representativeMoments(theme: ThemeColors, device: Device) throws {
        _ = try snapshot(theme, device, "playing", PlayFixtures.androidScreenshot(at: 0.1944))
        _ = try snapshot(theme, device, "active", PlayFixtures.active())
        _ = try snapshot(theme, device, "miss", PlayFixtures.miss())
        _ = try snapshot(theme, device, "late", PlayFixtures.late())
        _ = try snapshot(theme, device, "countdown", PlayFixtures.countdown())
    }

    @Test(arguments: AppTheme.all)
    func whatMattersInPlayIsVisible(theme: ThemeColors) throws {
        let device = Device.phone
        let layout = device.layout
        let scene = PlayFixtures.androidScreenshot(at: 0.1944)
        let sweep = scene.game.sweep
        let pixels = try Snapshot.render(device) { context, layout in
            let renderer = PlayRenderer(theme: theme, background: nil, font: Assets.font(theme))
            renderer.drawBackdrop(&context, layout: layout, sweep: sweep)
            renderer.draw(&context, layout: layout, scene: scene)
        }
        func pixel(_ x: Double, _ y: Double) -> (Int, Int) {
            (Int(layout.px(x) * device.scale), Int(layout.py(y) * device.scale))
        }

        let line = pixel(0.6, sweep.yAt(scene.displayMs))
        #expect(pixels.isClose(line.0, line.1, to: theme.judgeLine, within: 24))

        let above = pixel(0.45, sweep.yTop - 0.01)
        let below = pixel(0.45, sweep.yTop + 0.01)
        #expect(pixels.luminance(above.0, above.1) < pixels.luminance(below.0, below.1) * 0.95)

        let flesh = Geometry.noteRadius * 0.5
        func gapToTapColor(_ note: Note) -> Double {
            let at = pixel(note.x, note.headY(sweep) - flesh)
            let color = theme.tap.argb
            let gap = pixels.rgb(at.0, at.1) - SIMD3(Double((color >> 16) & 0xFF), Double((color >> 8) & 0xFF), Double(color & 0xFF))
            return (gap * gap).sum().squareRoot()
        }
        let taps = scene.game.notes.filter { $0.kind == .tap }
        let current = try #require(taps.first { $0.x == 0.7 })
        let next = try #require(taps.first { $0.x == 0.6 })
        #expect(gapToTapColor(current) * 2 < gapToTapColor(next))
    }

    @Test(arguments: AppTheme.all)
    func aNoteThatIsTooLateLosesItsColor(theme: ThemeColors) throws {
        let scene = PlayFixtures.late()
        let device = Device.phone
        let pixels = try Snapshot.render(device) { context, layout in
            PlayRenderer(theme: theme, background: nil, font: nil).draw(&context, layout: layout, scene: scene)
        }
        func saturation(_ note: Note) -> Double {
            let x = Int(device.layout.px(note.x) * device.scale)
            let y = Int(device.layout.py(note.headY(scene.game.sweep) - Geometry.noteRadius * 0.5) * device.scale)
            let rgb = pixels.rgb(x, y)
            return (rgb.max() - rgb.min()) / max(rgb.max(), 1)
        }
        #expect(saturation(scene.game.notes.first { $0.x == 0.3 }!) < 0.15)
        #expect(saturation(scene.game.notes.first { $0.x == 0.9 }!) > 0.4)
    }
}
