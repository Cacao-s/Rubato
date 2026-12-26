import RubatoCore
import CoreGraphics
import Foundation

/// Whole backdrops, painted once and shared by every screen that shows the same one.
final class BackdropCache: @unchecked Sendable {
    static let shared = BackdropCache()

    private struct Key: Equatable {
        let theme: String
        let layout: PlayLayout
        let top: Double
        let bottom: Double
        let art: Int
        let picture: UUID?
        let dim: Double
        let scale: CGFloat
    }

    private static let capacity = 3
    private let lock = NSLock()
    private var entries: [(key: Key, image: CGImage)] = []

    func image(_ theme: ThemeColors, layout: PlayLayout, sweep: Sweep, art: CGImage?, picture: PlayPicture?, scale: CGFloat) -> CGImage? {
        lock.lock()
        defer { lock.unlock() }
        let key = Key(
            theme: theme.id, layout: layout, top: sweep.yTop, bottom: sweep.yBot, art: art?.width ?? 0, picture: picture?.id, dim: picture?.dim ?? 0,
            scale: scale)
        if let index = entries.firstIndex(where: { $0.key == key }) {
            entries.append(entries.remove(at: index))
            return entries.last?.image
        }
        guard let painted = Self.paint(theme, layout, sweep, art, picture, scale) else { return nil }
        if entries.count >= Self.capacity { entries.removeFirst() }
        entries.append((key, painted))
        return painted
    }

    private static func paint(_ theme: ThemeColors, _ layout: PlayLayout, _ sweep: Sweep, _ art: CGImage?, _ picture: PlayPicture?, _ scale: CGFloat) -> CGImage? {
        let size = layout.surfaceSize
        return Bitmap.make(CGRect(origin: .zero, size: size), scale: scale, opaque: true) {
            $0.interpolationQuality = .high
            if let picture {
                $0.drawFilling(picture.image, size)
                $0.fillLinear(
                    CGRect(origin: .zero, size: size), [ColorStop(theme.bgTop, picture.dim, at: 0), ColorStop(theme.bgBottom, picture.dim, at: 1)],
                    from: .zero, to: CGPoint(x: 0, y: size.height))
            } else {
                theme.makeArt(layout).paintBackground($0, layout: layout, image: art)
            }
            $0.fill(.rect(0, 0, size.width, layout.py(sweep.yTop)), theme.outsideSweep)
            $0.fill(.rect(0, layout.py(sweep.yBot), size.width, size.height), theme.outsideSweep)
        }
    }
}
