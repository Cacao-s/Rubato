import Foundation

/// A song of the music library, as listed on S2.
public struct DeviceSong: Equatable, Identifiable, Sendable {
    public let uri: String
    public let title: String?
    public let artist: String?
    public let durationMs: Int64
    public let fileName: String?

    public init(uri: String, title: String?, artist: String?, durationMs: Int64, fileName: String?) {
        self.uri = uri
        self.title = title
        self.artist = artist
        self.durationMs = durationMs
        self.fileName = fileName
    }

    public var id: String { uri }
    public var displayTitle: String { title?.nilIfBlank ?? fileName?.droppingExtension() ?? "" }
}

/// What S2 was opened for.
public enum PickMode: Equatable, Sendable {
    case newGame
    case reassign(gameId: String, label: SongLabel)
    case importFind(label: SongLabel)

    public var hint: SongLabel? {
        switch self {
        case .newGame: nil
        case .reassign(_, let label), .importFind(let label): label
        }
    }
}

public enum SongListing {
    public struct Row: Equatable, Identifiable, Sendable {
        public let song: DeviceSong
        public let created: Bool
        public let maybe: Bool

        public var id: String { song.uri }
    }

    public static func rows(
        _ songs: [DeviceSong], query: String, createdUris: Set<String>, hint: SongLabel?
    ) -> [Row] {
        let needle = query.trimmingCharacters(in: .whitespacesAndNewlines)
        func trimmed(_ text: String?) -> String? {
            guard let text = text?.trimmingCharacters(in: .whitespacesAndNewlines), !text.isEmpty else { return nil }
            return text
        }
        func matches(_ text: String) -> Bool { text.range(of: needle, options: .caseInsensitive) != nil }
        let hintTitle = trimmed(hint?.title) ?? trimmed(hint?.fileName?.droppingExtension())
        let rows =
            songs
            .filter { needle.isEmpty || matches($0.displayTitle) || $0.artist.map(matches) == true }
            .map { song in
                Row(
                    song: song, created: createdUris.contains(song.uri),
                    maybe: hintTitle.map { song.displayTitle.equalsIgnoringCase($0) } ?? false)
            }
        return rows.filter(\.maybe) + rows.filter { !$0.maybe }
    }
}
