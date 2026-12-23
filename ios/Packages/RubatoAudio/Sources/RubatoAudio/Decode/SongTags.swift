import AVFoundation

public struct SongTags: Sendable {
    public var title: String?
    public var artist: String?
    public var durationMs: Int64
    public var artwork: Data?

    public init(title: String?, artist: String?, durationMs: Int64, artwork: Data?) {
        self.title = title
        self.artist = artist
        self.durationMs = durationMs
        self.artwork = artwork
    }

    public static func load(_ source: AudioSource) async throws -> SongTags {
        let (asset, _) = try await openAsset(source)
        do {
            let (duration, metadata) = try await asset.load(.duration, .commonMetadata)
            guard duration.isNumeric, duration.seconds > 0 else { throw AudioDecodeException("no duration") }
            return SongTags(
                title: try await string(.commonIdentifierTitle, metadata),
                artist: try await string(.commonIdentifierArtist, metadata),
                durationMs: Int64(duration.seconds * 1000),
                artwork: try await item(.commonIdentifierArtwork, metadata)?.load(.dataValue))
        } catch let error as AudioDecodeException {
            throw error
        } catch let error as CancellationError {
            throw error
        } catch {
            throw AudioDecodeException("cannot read tags", underlying: error)
        }
    }

    private static func item(_ id: AVMetadataIdentifier, _ metadata: [AVMetadataItem]) -> AVMetadataItem? {
        AVMetadataItem.metadataItems(from: metadata, filteredByIdentifier: id).first
    }

    private static func string(_ id: AVMetadataIdentifier, _ metadata: [AVMetadataItem]) async throws -> String? {
        let value = try await item(id, metadata)?.load(.stringValue)?.trimmingCharacters(in: .whitespacesAndNewlines)
        return value?.isEmpty == false ? value : nil
    }
}
