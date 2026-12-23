import RubatoCore
import RubatoRender
import SwiftUI

@MainActor
enum BackgroundImages {
    private static var images: [String: CGImage] = [:]

    static func image(_ theme: ThemeColors) -> CGImage? {
        guard let file = theme.backgroundFile else { return nil }
        if let image = images[file] { return image }
        guard let url = Bundle.main.url(forResource: file, withExtension: nil),
            let image = UIImage(contentsOfFile: url.path)?.preparingForDisplay()?.cgImage
        else { return nil }
        images[file] = image
        return image
    }

    static func thumbnail(_ theme: ThemeColors) -> CGImage? {
        let key = "thumbnail-\(theme.id)"
        if let image = images[key] { return image }
        guard let file = theme.backgroundFile, let url = Bundle.main.url(forResource: file, withExtension: nil),
            let image = UIImage(contentsOfFile: url.path)?.preparingThumbnail(of: CGSize(width: 480, height: 270))?.cgImage
        else { return nil }
        images[key] = image
        return image
    }
}

struct PlayBackdrop: View {
    static let sweep = Sweep(periodMs: 2000, originMs: 0, yTop: Geometry.yTop, yBot: Geometry.yBot, firstDir: .down)
    private static let open = Sweep(periodMs: 2000, originMs: 0, yTop: 0, yBot: 1, firstDir: .down)

    @Environment(\.appTheme) private var theme
    @Environment(\.displayScale) private var displayScale
    @Environment(\.layout) private var metrics

    var body: some View {
        let sweep = metrics.roomy ? Self.open : Self.sweep
        let renderer = PlayRenderer(theme: theme, background: BackgroundImages.image(theme), font: nil)
        ZStack {
            Canvas { context, size in
                let width = max(size.width, size.height * CGFloat(Geometry.aspect))
                let layout = PlayLayout.fit(surfaceWidth: Int(width * displayScale), surfaceHeight: Int(size.height * displayScale))
                context.translateBy(x: -min((width - size.width) / 2, 72), y: 0)
                context.scaleBy(x: 1 / displayScale, y: 1 / displayScale)
                renderer.drawBackdrop(&context, layout: layout, sweep: sweep)
            }
            LinearGradient(
                colors: [theme.bgTop.color(alpha: 0.78), theme.bgBottom.color(alpha: 0.5)], startPoint: .top, endPoint: .bottom)
        }
        .ignoresSafeArea()
        .accessibilityHidden(true)
    }
}
