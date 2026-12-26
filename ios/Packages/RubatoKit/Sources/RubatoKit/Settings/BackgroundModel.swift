import Combine
import CoreGraphics
import Foundation
import RubatoRender

/// The player's own picture behind the notes: chosen on S19, drawn on S5.
@MainActor
public final class BackgroundModel: ObservableObject {
    /// The picture without blur, small, for S19. Nil when there is none.
    @Published public private(set) var preview: CGImage?
    /// False until `loadPreview()` has looked.
    @Published public private(set) var loaded = false
    @Published public private(set) var busy = false
    /// The last chosen file was not a picture, or it could not be stored.
    @Published public private(set) var failed = false

    /// What the play screen draws; nil means the background of the theme.
    public private(set) var picture: PlayPicture?

    private let settings: SettingsState
    private let store: BackgroundStore
    private var preparedBlur: Int?

    init(settings: SettingsState, store: BackgroundStore) {
        self.settings = settings
        self.store = store
    }

    public func loadPreview() async {
        preview = (try? await offMain { [store] in try store.load().flatMap { PictureCodec.image($0, maxEdge: PictureCodec.previewMaxEdge) } }) ?? nil
        loaded = true
    }

    /// Stores `photo` as the picture of every game and switches it on.
    public func choose(_ photo: Data?) async {
        busy = true
        defer { busy = false }
        let image: CGImage? = (try? await offMain { [store] in
            guard let photo, let jpeg = PictureCodec.stored(photo) else { return nil }
            try store.save(jpeg)
            return PictureCodec.image(jpeg, maxEdge: PictureCodec.previewMaxEdge)
        }) ?? nil
        failed = image == nil
        guard let image else { return }
        preview = image
        release()
        settings.setBackground { $0.on = true }
    }

    public func remove() async {
        guard (try? await offMain { [store] in try store.delete() }) != nil else { return }
        settings.setBackground { $0.on = false }
        preview = nil
        failed = false
        release()
    }

    public func forgetFailure() { failed = false }

    /// Reads and blurs the picture, so that the play screen opens with it.
    func prepare() async {
        let wanted = settings.game.background
        guard wanted.on else { return release() }
        if preparedBlur != wanted.blur {
            let image: CGImage? = (try? await offMain { [store] in
                try store.load().flatMap { PictureCodec.image($0, maxEdge: PictureCodec.storedMaxEdge) }
                    .flatMap { PictureCodec.blurred($0, percent: wanted.blur) }
            }) ?? nil
            picture = image.map { PlayPicture(image: $0, dim: 0) }
            preparedBlur = image == nil ? nil : wanted.blur
        }
        picture?.dim = Double(wanted.dim) / 100
    }

    func release() {
        picture = nil
        preparedBlur = nil
    }

    /// Frees both pictures.
    func reset() {
        release()
        preview = nil
        loaded = false
    }
}
