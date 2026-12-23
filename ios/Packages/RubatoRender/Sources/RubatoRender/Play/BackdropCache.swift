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
        let picture: Int
        let scale: CGFloat
    }

    private static let capacity = 3
    private let lock = NSLock()
    private var entries: [(key: Key, image: CGImage)] = []

    func image(_ theme: ThemeColors, layout: PlayLayout, sweep: Sweep, picture: CGImage?, scale: CGFloat) -> CGImage? {
        lock.lock()
        defer { lock.unlock() }
        let key = Key(theme: theme.id, layout: layout, top: sweep.yTop, bottom: sweep.yBot, picture: picture?.width ?? 0, scale: scale)
        if let index = entries.firstIndex(where: { $0.key == key }) {
            entries.append(entries.remove(at: index))
            return entries.last?.image
        }
        guard let painted = Self.paint(theme, layout, sweep, picture, scale) else { return nil }
        if entries.count >= Self.capacity { entries.removeFirst() }
        entries.append((key, painted))
        return painted
    }

    private static func paint(_ theme: ThemeColors, _ layout: PlayLayout, _ sweep: Sweep, _ picture: CGImage?, _ scale: CGFloat) -> CGImage? {
        let size = layout.surfaceSize
        return Bitmap.make(CGRect(origin: .zero, size: size), scale: scale, opaque: true) {
            $0.interpolationQuality = .high
            theme.makeArt(layout).paintBackground($0, layout: layout, image: picture)
            $0.fill(.rect(0, 0, size.width, layout.py(sweep.yTop)), theme.outsideSweep)
            $0.fill(.rect(0, layout.py(sweep.yBot), size.width, size.height), theme.outsideSweep)
        }
    }
}
