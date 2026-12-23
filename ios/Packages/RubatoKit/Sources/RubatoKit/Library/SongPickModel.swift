import Combine

/// The song list of S2.
@MainActor
public final class SongPickModel: ObservableObject {
    @Published public var query = ""
    @Published public private(set) var access: LibraryAccess
    /// Nil while the library is being read.
    @Published public private(set) var songs: [DeviceSong]?

    private let library: any SongLibrary
    private let hint: SongLabel?
    private let createdUris: () -> Set<String>
    private let onAccessChanged: () -> Void

    init(
        library: any SongLibrary, hint: SongLabel?, createdUris: @escaping () -> Set<String>,
        onAccessChanged: @escaping () -> Void
    ) {
        self.library = library
        self.hint = hint
        self.createdUris = createdUris
        self.onAccessChanged = onAccessChanged
        access = library.access
    }

    /// Reads the access again and lists the songs. Call when S2 opens and when the app comes back.
    public func load() async {
        let current = library.access
        if current != access {
            access = current
            onAccessChanged()
        }
        guard access == .authorized else { return }
        songs = (try? await offMain { [library] in library.songs() }) ?? []
    }

    public func requestAccess() async {
        access = await library.requestAccess()
        onAccessChanged()
        await load()
    }

    /// Filtered by `query`; songs that look like the wanted one come first.
    public var rows: [SongListing.Row] {
        SongListing.rows(songs ?? [], query: query, createdUris: createdUris(), hint: hint)
    }
}
