import Foundation
import RubatoCore
import SwiftUI
import Testing

@testable import RubatoRender

/// Port of PlayRendererFrameTest.kt: hundreds of frames of the demo chart must reuse what was prepared and not grow memory.
@MainActor
@Suite(.serialized, .timeLimit(.minutes(4)))
struct PlayFrameTests {
    private static let frames = 900
    private static let warmUp = 90

    private func demoScene() throws -> PlayScene {
        let text = try String(contentsOf: Assets.main.appending(path: "assets/demo/demo-chart.json"), encoding: .utf8)
        let game = PlayGame(
            chart: try ChartJson.decode(text), rangeStartMs: 0, rangeEndMs: 90_000, judgeConfig: JudgeConfig(), tPre: .onePass, compensationMs: 0)
        game.start()
        let scene = PlayScene(game: game, silent: true)
        scene.difficultyLabel = "難度 41"
        scene.silentLabel = "無聲"
        return scene
    }

    @Test(arguments: AppTheme.all)
    func framesReuseWhatWasPrepared(theme: ThemeColors) throws {
        let scene = try demoScene()
        let renderer = PlayRenderer(theme: theme, background: Assets.background(theme), font: Assets.font(theme))
        let device = Device.phone
        let cues = PlayGame.HitCount()
        let canvas = CGContext(
            data: nil, width: Int(CGFloat(device.width) * device.scale), height: Int(CGFloat(device.height) * device.scale), bitsPerComponent: 8,
            bytesPerRow: 0, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        var recorded: [Double] = []
        var timeMs = 10_000.0

        func frame() {
            autoreleasepool {
                scene.game.advance({ timeMs }, cues: cues)
                scene.game.snapshot(scene.frame, displayMs: timeMs)
                scene.displayMs = timeMs
                let image = ImageRenderer(content: Canvas { context, _ in
                    let start = ContinuousClock.now
                    renderer.draw(&context, layout: device.layout, scene: scene)
                    recorded.append((ContinuousClock.now - start) / .milliseconds(1))
                }.frame(width: CGFloat(device.width), height: CGFloat(device.height)))
                image.render(rasterizationScale: device.scale) { _, draw in draw(canvas) }
                timeMs += 1000.0 / 120
            }
        }

        for _ in 0..<Self.warmUp { frame() }
        let prepared = try #require(renderer.prepared)
        let footprint = memoryFootprint()
        recorded.removeAll()
        let start = ContinuousClock.now
        for _ in 0..<Self.frames { frame() }
        let whole = (ContinuousClock.now - start) / .milliseconds(1) / Double(Self.frames)
        let grownKB = (memoryFootprint() - footprint) / 1024
        let sorted = recorded.sorted()
        let average = sorted.reduce(0, +) / Double(sorted.count)
        print(
            String(
                format: "%@: draw calls avg %.3f ms, p99 %.3f ms, max %.3f ms; with CPU rasterization avg %.2f ms; memory %+d KB",
                theme.id, average, sorted[sorted.count * 99 / 100], sorted.last!, whole, grownKB))

        #expect(renderer.prepared === prepared)
        #expect(average < 4)
        #expect(grownKB < 4 * 1024)
    }

    @Test func aNewSizeOrANewGamePreparesAgain() throws {
        let renderer = PlayRenderer(theme: AppTheme.starTrail, background: nil, font: nil)
        let scene = PlayFixtures.late()
        func prepared(_ device: Device, _ scene: PlayScene) throws -> PreparedPlay? {
            _ = try Snapshot.render(device) { context, layout in renderer.draw(&context, layout: layout, scene: scene) }
            return renderer.prepared
        }
        let first = try prepared(.phone, scene)
        #expect(try prepared(.phone, scene) === first)
        let resized = try prepared(.tablet, scene)
        #expect(resized !== first)
        #expect(try prepared(.tablet, PlayFixtures.late()) !== resized)
    }

    private func memoryFootprint() -> Int {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<integer_t>.size)
        _ = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) { task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count) }
        }
        return Int(info.phys_footprint)
    }
}
