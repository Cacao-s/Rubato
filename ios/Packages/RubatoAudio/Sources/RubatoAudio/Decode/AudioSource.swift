import Foundation

public enum AudioSource: Hashable, Sendable {
    case contentUri(URL)
    case filePath(String)
    case asset(String)

    func resolve(bundle: Bundle = .main) throws -> URL {
        switch self {
        case .contentUri(let url):
            if url.isFileURL { return try Self.readable(url) }
            return url
        case .filePath(let path):
            return try Self.readable(URL(fileURLWithPath: path))
        case .asset(let path):
            let name = (path as NSString).lastPathComponent
            let candidates = [bundle.resourceURL?.appendingPathComponent(path), bundle.url(forResource: name, withExtension: nil)]
            guard let url = candidates.compactMap({ $0 }).first(where: { FileManager.default.isReadableFile(atPath: $0.path) })
            else { throw SongUnavailableException("not found: \(path)") }
            return url
        }
    }

    private static func readable(_ url: URL) throws -> URL {
        guard FileManager.default.isReadableFile(atPath: url.path) else {
            throw SongUnavailableException("not found: \(url.lastPathComponent)")
        }
        return url
    }
}

public struct SongUnavailableException: Error, CustomStringConvertible {
    public let description: String
    public let underlying: (any Error)?

    public init(_ description: String, underlying: (any Error)? = nil) {
        self.description = description
        self.underlying = underlying
    }
}

public struct AudioDecodeException: Error, CustomStringConvertible {
    public let description: String
    public let underlying: (any Error)?

    public init(_ description: String, underlying: (any Error)? = nil) {
        self.description = description
        self.underlying = underlying
    }
}

/// The file is fine, but it holds a codec the app does not play.
public struct UnsupportedAudioException: Error, CustomStringConvertible {
    public let description: String

    public init(_ description: String) { self.description = description }
}

/// The song is copy-protected.
public struct ProtectedAudioException: Error, CustomStringConvertible {
    public let description: String

    public init(_ description: String) { self.description = description }
}
