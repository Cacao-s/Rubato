import RubatoCore
import SwiftUI
import Testing

@testable import RubatoRender

@MainActor
@Suite(.serialized, .timeLimit(.minutes(2)))
struct SpriteTests {
    private let layout = Device.tablet.layout

    private func sprites(_ theme: ThemeColors) -> NoteSprites { NoteSprites(art: theme.makeArt(layout), layout: layout, scale: 2) }

    @Test(arguments: AppTheme.all)
    func aShapeIsPaintedOncePerLook(theme: ThemeColors) {
        let sprites = sprites(theme)
        var painted = 0
        func dust(_ color: ThemeColor, _ alpha: Double) {
            _ = sprites.sprite(.dust, color, alpha: alpha, bounds: .around(4)) { _ in painted += 1 }
        }
        for _ in 0..<3 { dust(theme.tap, 1) }
        #expect(painted == 1)
        dust(theme.tap, AppTheme.nextPassAlpha)
        dust(theme.hold, 1)
        #expect(painted == 3)
    }

    @Test(arguments: AppTheme.all)
    func screensThatShowTheSameBackdropShareOnePainting(theme: ThemeColors) throws {
        let sweep = PlayFixtures.chart([]).sweep
        func paint(_ layout: PlayLayout, scale: CGFloat = 1) throws -> CGImage {
            try #require(BackdropCache.shared.image(theme, layout: layout, sweep: sweep, art: nil, picture: nil, scale: scale))
        }
        let first = try paint(layout)
        #expect(try paint(layout) === first)
        #expect(try paint(layout, scale: 2).width == 2 * first.width)
        #expect(try paint(Device.phone.layout) !== first)
        #expect(try paint(layout) === first)
        #expect(first.alphaInfo == .noneSkipFirst)
    }

    @Test(arguments: AppTheme.all)
    func ownPictureReplacesTheBackgroundOfTheTheme(theme: ThemeColors) throws {
        let red = try #require(Bitmap.make(CGRect(x: 0, y: 0, width: 4, height: 4), scale: 1, opaque: true) { $0.fill(.rect(0, 0, 4, 4), ThemeColor(0xFFFF_0000)) })
        let sweep = PlayFixtures.chart([]).sweep
        var picture = PlayPicture(image: red, dim: 0)
        func middle() throws -> SIMD3<Double> {
            let painted = try #require(BackdropCache.shared.image(theme, layout: layout, sweep: sweep, art: nil, picture: picture, scale: 1))
            var pixel = [UInt8](repeating: 0, count: 4)
            let context = CGContext(
                data: &pixel, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: Bitmap.colorSpace,
                bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)
            context?.draw(painted, in: CGRect(x: -painted.width / 2, y: -painted.height / 2, width: painted.width, height: painted.height))
            return SIMD3(Double(pixel[0]), Double(pixel[1]), Double(pixel[2]))
        }
        #expect(try middle() == SIMD3(255, 0, 0))
        picture.dim = 0.5
        let mixed = try middle()
        #expect(mixed.x < 255 && mixed.x > 100 && mixed.z > 5)
    }

    @Test func tryingALevelShowsALabelWhereTheScoreWas() throws {
        let scene = PlayFixtures.androidScreenshot(at: 0.1944)
        let renderer = PlayRenderer(theme: AppTheme.starTrail, background: nil, font: Assets.font(AppTheme.starTrail))
        func corner(score: Int64, trial: String?) throws -> [SIMD3<Double>] {
            scene.frame.score = score
            scene.trialLabel = trial
            let pixels = try Snapshot.render(.phone, save: trial.map { _ in "play-trial-theme_1-phone" }) { context, layout in
                renderer.drawBackdrop(&context, layout: layout, sweep: scene.game.sweep)
                renderer.draw(&context, layout: layout, scene: scene)
            }
            let area = Device.phone.layout
            return stride(from: 0.80, to: 0.98, by: 0.002).flatMap { x in
                stride(from: 0.02, to: 0.10, by: 0.004).map { y in pixels.rgb(Int(area.px(x) * 3), Int(area.py(y) * 3)) }
            }
        }
        #expect(try corner(score: 0, trial: nil) != corner(score: 888_888, trial: nil))
        #expect(try corner(score: 0, trial: "試玩") == corner(score: 888_888, trial: "試玩"))
        #expect(try corner(score: 0, trial: "試玩") != corner(score: 0, trial: " "))
    }
}
