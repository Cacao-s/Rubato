import CoreGraphics
import Foundation

/// Where a `song_uri` points. Unknown ones (an Android backup) have no file here.
public enum SongLocation: Equatable, Sendable {
    case asset(path: String)
    case file(name: String)
    case library(persistentId: UInt64)
    case unknown(String)
}

public enum SongSources {
    static let assetPrefix = "asset:"
    static let filePrefix = "songs/"
    static let libraryPrefix = "ipod-library:"

    public static func encode(_ location: SongLocation) -> String {
        switch location {
        case .asset(let path): assetPrefix + path
        case .file(let name): filePrefix + name
        case .library(let id): libraryPrefix + String(id)
        case .unknown(let uri): uri
        }
    }

    public static func decode(_ uri: String) -> SongLocation {
        if uri.hasPrefix(assetPrefix) { return .asset(path: String(uri.dropFirst(assetPrefix.count))) }
        if uri.hasPrefix(filePrefix) {
            let name = String(uri.dropFirst(filePrefix.count))
            return ["", ".", ".."].contains(name) || name.contains("/") ? .unknown(uri) : .file(name: name)
        }
        if uri.hasPrefix(libraryPrefix), let id = UInt64(uri.dropFirst(libraryPrefix.count)) {
            return .library(persistentId: id)
        }
        return .unknown(uri)
    }
}

/// Files shipped with the app: `demo/`, `themes/`, `licenses/`.
public struct AppResources: Sendable {
    public let root: URL

    public init(root: URL) { self.root = root }

    public static var main: AppResources { AppResources(root: Bundle.main.resourceURL ?? Bundle.main.bundleURL) }

    public func url(_ path: String) -> URL { root.appendingPathComponent(path) }
}

/// The songs copied into the app, and the way from a `song_uri` to a readable URL.
public final class SongFiles: Sendable {
    public static let directoryName = "Songs"
    static let extensions: Set<String> = ["mp3", "m4a", "aac", "mp4", "m4b", "wav", "wave", "flac", "ogg", "oga", "opus", "webm"]
    private static let protectedExtension = "m4p"

    private let directory: URL
    private let resources: AppResources
    private let library: any SongLibrary
    private let copied = Locked<Set<String>>([])

    public init(root: URL, resources: AppResources, library: any SongLibrary) {
        directory = root.appendingPathComponent(Self.directoryName, isDirectory: true)
        self.resources = resources
        self.library = library
    }

    /// Copies a picked file into the app. Returns its `song_uri`; the same content gets the same one again.
    public func importFile(_ source: URL) throws -> String {
        let ext = source.pathExtension.lowercased()
        if ext == Self.protectedExtension { throw ProtectedSongException() }
        guard Self.extensions.contains(ext) else { throw UnsupportedSongException() }
        let name: String
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            name = try source.readingScoped { url in
                if let existing = existingCopy(of: url, ext: ext) { return existing }
                let name = UUID().uuidString.lowercased() + "." + ext
                try FileManager.default.copyItem(at: url, to: directory.appendingPathComponent(name))
                return name
            }
        } catch {
            throw SongUnavailableException("cannot copy \(source.lastPathComponent): \(error.localizedDescription)")
        }
        copied.withLock { _ = $0.insert(name) }
        return SongSources.encode(.file(name: name))
    }

    private func existingCopy(of url: URL, ext: String) -> String? {
        func size(_ url: URL) -> Int? { try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize }
        guard let wanted = size(url) else { return nil }
        let names = (try? FileManager.default.contentsOfDirectory(atPath: directory.path)) ?? []
        return names.first { name in
            let copy = directory.appendingPathComponent(name)
            return copy.pathExtension == ext && size(copy) == wanted
                && FileManager.default.contentsEqual(atPath: copy.path, andPath: url.path)
        }
    }

    public func url(_ songUri: String) -> URL? {
        switch SongSources.decode(songUri) {
        case .asset(let path): resources.url(path)
        case .file(let name): directory.appendingPathComponent(name)
        case .library(let id): library.assetURL(id)
        case .unknown: nil
        }
    }

    /// The entry of the music library behind a `song_uri`.
    func librarySong(_ songUri: String) -> DeviceSong? {
        guard case .library(let id) = SongSources.decode(songUri) else { return nil }
        return library.song(id)
    }

    func libraryCover(_ songUri: String, maxEdge: Int) -> CGImage? {
        guard case .library(let id) = SongSources.decode(songUri) else { return nil }
        return library.cover(id, maxEdge: maxEdge)
    }

    public func isReadable(_ songUri: String?) -> Bool {
        guard let songUri, let url = url(songUri) else { return false }
        return url.isFileURL ? FileManager.default.isReadableFile(atPath: url.path) : true
    }

    /// Deletes the copy behind a `song_uri` no game uses any more.
    public func release(_ songUri: String?) {
        guard let songUri, case .file(let name) = SongSources.decode(songUri) else { return }
        try? FileManager.default.removeItem(at: directory.appendingPathComponent(name))
    }

    /// Deletes copies left behind by an earlier run, keeping what games use and what this run copied.
    public func removeUnused(keep songUris: Set<String>, includingNew: Bool = false) {
        let names = (try? FileManager.default.contentsOfDirectory(atPath: directory.path)) ?? []
        let fresh = includingNew ? [] : copied.withLock { $0 }
        for name in names where !fresh.contains(name) {
            let uri = SongSources.encode(.file(name: name))
            if !songUris.contains(uri) { release(uri) }
        }
    }
}

extension URL {
    /// Reads a file the user picked in another app, waiting for iCloud to deliver it when needed.
    func readingScoped<T>(_ body: (URL) throws -> T) throws -> T {
        let scoped = startAccessingSecurityScopedResource()
        defer { if scoped { stopAccessingSecurityScopedResource() } }
        var failure: NSError?
        var result: Result<T, any Error>?
        NSFileCoordinator().coordinate(readingItemAt: self, options: .withoutChanges, error: &failure) { url in
            result = Result { try body(url) }
        }
        if let failure { throw failure }
        guard let result else { throw CocoaError(.fileReadUnknown) }
        return try result.get()
    }
}
