import RubatoKit
import RubatoRender
import SwiftUI

@MainActor
enum CoverCache {
    private static let songs = NSCache<NSString, UIImage>()
    private static var defaults: [String: UIImage] = [:]

    static func cached(_ uri: String?) -> UIImage? { uri.flatMap { songs.object(forKey: $0 as NSString) } }

    static func store(_ image: UIImage, for uri: String) { songs.setObject(image, forKey: uri as NSString) }

    static func themeCover(_ theme: ThemeColors) -> UIImage? {
        if let image = defaults[theme.id] { return image }
        guard let url = Bundle.main.url(forResource: theme.coverFile, withExtension: nil),
            let image = UIImage(contentsOfFile: url.path)
        else { return nil }
        defaults[theme.id] = image
        return image
    }
}

struct CoverLoader: Equatable {
    private let owner: AppModel?

    init(_ owner: AppModel? = nil) { self.owner = owner }

    static func == (a: CoverLoader, b: CoverLoader) -> Bool { a.owner === b.owner }

    @MainActor
    func callAsFunction(_ songUri: String) async -> CGImage? { await owner?.cover(songUri) }
}

extension EnvironmentValues {
    @Entry var loadCover = CoverLoader()
}

struct CoverImage: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.loadCover) private var loadCover
    @Environment(\.layout) private var layout
    @State private var loaded: (uri: String, image: UIImage)?
    let songUri: String?
    let size: CGFloat

    init(_ songUri: String?, size: CGFloat) {
        self.songUri = songUri
        self.size = size
    }

    private var image: UIImage? {
        if let loaded, loaded.uri == songUri { return loaded.image }
        return CoverCache.cached(songUri) ?? CoverCache.themeCover(theme)
    }

    var body: some View {
        let edge = layout.scaled(size)
        let shape = RoundedRectangle(cornerRadius: max(6, edge * 0.14), style: .continuous)
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Image(systemName: "music.note").foregroundStyle(theme.tint)
            }
        }
        .frame(width: edge, height: edge)
        .background(theme.control)
        .clipShape(shape)
        .overlay(shape.strokeBorder(theme.imageOutline, lineWidth: 1))
        .accessibilityHidden(true)
        .task(id: songUri) {
            guard let songUri, CoverCache.cached(songUri) == nil else { return }
            guard let cover = await loadCover(songUri).map(UIImage.init(cgImage:)) else { return }
            CoverCache.store(cover, for: songUri)
            loaded = (songUri, cover)
        }
    }
}
