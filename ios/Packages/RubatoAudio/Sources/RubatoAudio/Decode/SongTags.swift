import AVFoundation

public struct SongTags: Sendable {
    private static let formats: Set<AudioFormatID> = [
        kAudioFormatMPEGLayer3, kAudioFormatMPEG4AAC, kAudioFormatMPEG4AAC_HE, kAudioFormatMPEG4AAC_HE_V2,
        kAudioFormatMPEG4AAC_LD, kAudioFormatMPEG4AAC_ELD, kAudioFormatAppleLossless, kAudioFormatLinearPCM, kAudioFormatFLAC,
    ]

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

    /// Throws `UnsupportedAudioException` for a codec the app does not play.
    public static func load(_ source: AudioSource) async throws -> SongTags {
        if let song = try PacketSong.open(source) { return try load(song) }
        let (asset, track) = try await openAsset(source)
        do {
            let codecs = try await track.load(.formatDescriptions).map(\.mediaSubType.rawValue)
            guard codecs.allSatisfy(formats.contains) else { throw UnsupportedAudioException("codec \(codecs)") }
            let (length, metadata) = try await asset.load(.duration, .commonMetadata)
            let duration = min(length, try await track.load(.timeRange).end)
            guard duration.isNumeric, duration.seconds > 0 else { throw AudioDecodeException("no duration") }
            let durationMs = Int64(duration.seconds * 1000)
            if codecs == [kAudioFormatFLAC], asset.url.isFileURL, let file = try? Data(contentsOf: asset.url, options: .alwaysMapped),
                let tags = XiphComments(flac: file)
            {
                return SongTags(title: tags.title, artist: tags.artist, durationMs: durationMs, artwork: tags.artwork)
            }
            return SongTags(
                title: try await string(.commonIdentifierTitle, metadata),
                artist: try await string(.commonIdentifierArtist, metadata),
                durationMs: durationMs,
                artwork: try await item(.commonIdentifierArtwork, metadata)?.load(.dataValue))
        } catch let error where error is AudioDecodeException || error is UnsupportedAudioException || error is CancellationError {
            throw error
        } catch {
            throw AudioDecodeException("cannot read tags", underlying: error)
        }
    }

    private static func load(_ song: PacketSong) throws -> SongTags {
        let durationMs = try song.file.durationMs()
        guard durationMs > 0 else { throw AudioDecodeException("no duration") }
        let tags = song.file.tags
        return SongTags(title: tags.title, artist: tags.artist, durationMs: durationMs, artwork: tags.artwork)
    }

    private static func item(_ id: AVMetadataIdentifier, _ metadata: [AVMetadataItem]) -> AVMetadataItem? {
        AVMetadataItem.metadataItems(from: metadata, filteredByIdentifier: id).first
    }

    private static func string(_ id: AVMetadataIdentifier, _ metadata: [AVMetadataItem]) async throws -> String? {
        let value = try await item(id, metadata)?.load(.stringValue)?.trimmingCharacters(in: .whitespacesAndNewlines)
        return value?.isEmpty == false ? value : nil
    }
}
