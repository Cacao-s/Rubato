import CoreGraphics
import Foundation

#if os(iOS)
    import MediaPlayer
#endif

public enum LibraryAccess: Sendable {
    case notDetermined
    case denied
    case restricted
    case authorized
}

/// The music library of the device.
public protocol SongLibrary: Sendable {
    var access: LibraryAccess { get }
    func requestAccess() async -> LibraryAccess
    /// Downloaded songs without copy protection, by title.
    func songs() -> [DeviceSong]
    func song(_ persistentId: UInt64) -> DeviceSong?
    func assetURL(_ persistentId: UInt64) -> URL?
    func cover(_ persistentId: UInt64, maxEdge: Int) -> CGImage?
}

/// No library: macOS, previews and tests.
public struct EmptySongLibrary: SongLibrary {
    public init() {}
    public var access: LibraryAccess { .denied }
    public func requestAccess() async -> LibraryAccess { .denied }
    public func songs() -> [DeviceSong] { [] }
    public func song(_ persistentId: UInt64) -> DeviceSong? { nil }
    public func assetURL(_ persistentId: UInt64) -> URL? { nil }
    public func cover(_ persistentId: UInt64, maxEdge: Int) -> CGImage? { nil }
}

#if os(iOS)
    public struct MediaSongLibrary: SongLibrary {
        public init() {}

        public var access: LibraryAccess { Self.access(MPMediaLibrary.authorizationStatus()) }

        public func requestAccess() async -> LibraryAccess { Self.access(await MPMediaLibrary.requestAuthorization()) }

        private static func access(_ status: MPMediaLibraryAuthorizationStatus) -> LibraryAccess {
            switch status {
            case .authorized: .authorized
            case .restricted: .restricted
            case .notDetermined: .notDetermined
            default: .denied
            }
        }

        public func songs() -> [DeviceSong] {
            guard access == .authorized else { return [] }
            let query = MPMediaQuery.songs()
            query.addFilterPredicate(MPMediaPropertyPredicate(value: false, forProperty: MPMediaItemPropertyIsCloudItem))
            return (query.items ?? []).compactMap(Self.song)
        }

        public func song(_ persistentId: UInt64) -> DeviceSong? { item(persistentId).flatMap(Self.song) }

        public func assetURL(_ persistentId: UInt64) -> URL? {
            guard let item = item(persistentId), Self.isPlayable(item) else { return nil }
            return item.assetURL
        }

        public func cover(_ persistentId: UInt64, maxEdge: Int) -> CGImage? {
            item(persistentId)?.artwork?.image(at: CGSize(width: maxEdge, height: maxEdge))?.cgImage
        }

        private func item(_ persistentId: UInt64) -> MPMediaItem? {
            guard access == .authorized else { return nil }
            let query = MPMediaQuery(filterPredicates: [
                MPMediaPropertyPredicate(value: persistentId, forProperty: MPMediaItemPropertyPersistentID)
            ])
            return query.items?.first
        }

        private static func isPlayable(_ item: MPMediaItem) -> Bool {
            !item.hasProtectedAsset && !item.isCloudItem && item.assetURL != nil
        }

        private static func song(_ item: MPMediaItem) -> DeviceSong? {
            guard isPlayable(item) else { return nil }
            let durationMs = Int64((item.playbackDuration * 1000).rounded())
            guard durationMs > 0 else { return nil }
            return DeviceSong(
                uri: SongSources.encode(.library(persistentId: item.persistentID)), title: item.title?.nilIfBlank,
                artist: item.artist?.nilIfBlank, durationMs: durationMs, fileName: nil)
        }
    }
#endif
