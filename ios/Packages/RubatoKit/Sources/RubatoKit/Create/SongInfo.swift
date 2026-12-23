import Foundation

/// The song picked on S2.
public struct SongInfo: Equatable, Sendable {
    public var uri: String
    public var title: String?
    public var artist: String?
    public var durationMs: Int64
    public var fileName: String?
    /// The title stored in the file; nil when it has none. Only tagged titles are compared (S16).
    public var tagTitle: String?
    public var sourceKind: String

    public init(
        uri: String, title: String?, artist: String?, durationMs: Int64, fileName: String? = nil,
        tagTitle: String? = nil, sourceKind: String = SongKind.document
    ) {
        self.uri = uri
        self.title = title
        self.artist = artist
        self.durationMs = durationMs
        self.fileName = fileName
        self.tagTitle = tagTitle
        self.sourceKind = sourceKind
    }

    var ref: SongRef {
        SongRef(
            uri: uri, source: sourceKind, title: tagTitle, artist: artist, fileName: fileName, durationMs: durationMs)
    }
}

struct SongInfoLoader: Sendable {
    let files: SongFiles
    let decoder: any SongDecoding

    /// `fileName` is the name the user knows; the copy in the app has another one.
    func load(_ uri: String, sourceKind: String, fileName: String? = nil) async throws -> SongInfo {
        guard let url = files.url(uri) else { throw SongUnavailableException("no file for \(uri)") }
        let info = try await decoder.info(url)
        guard info.durationMs > 0 else { throw SongUnavailableException("no duration: \(uri)") }
        let listed = files.librarySong(uri)
        let tag = listed?.title ?? info.title?.nilIfBlank
        return SongInfo(
            uri: uri, title: tag ?? fileName?.droppingExtension(), artist: listed?.artist ?? info.artist?.nilIfBlank,
            durationMs: info.durationMs, fileName: fileName, tagTitle: tag, sourceKind: sourceKind)
    }
}
