import Foundation
import RubatoCore

struct AudioPacket {
    var data: Data
    /// Frames of the stream up to and including this packet, where the file says so.
    var endGranule: Int64?
    /// Where the stream ends, on every packet of its last page.
    var limitGranule: Int64?
    var dropFrames = 0

    var isLastPage: Bool { limitGranule != nil }
}

struct PacketTags: Sendable {
    var title: String?
    var artist: String?
    var artwork: Data?

    init() {}

    init(_ comments: XiphComments) {
        title = comments.title
        artist = comments.artist
        artwork = comments.artwork
    }
}

protocol PacketReader {
    mutating func next() throws -> AudioPacket?
}

protocol PacketFile: Sendable {
    var codec: PacketCodec { get }
    var tags: PacketTags { get }
    func packets() -> any PacketReader
    func durationMs() throws -> Int64
}

/// A song in a container AVFoundation does not read on every supported iOS: Ogg and WebM.
struct PacketSong: Sendable {
    let file: any PacketFile

    /// Nil when the file is something for AVFoundation.
    static func open(_ source: AudioSource) throws -> PacketSong? {
        let url = try source.resolve()
        guard url.isFileURL, let data = try? Data(contentsOf: url, options: .alwaysMapped) else { return nil }
        if data.starts(with: "OggS") { return PacketSong(file: try OggFile(data)) }
        if data.starts(with: [0x1A, 0x45, 0xDF, 0xA3]) { return PacketSong(file: try WebmFile(data)) }
        return nil
    }

    /// How long a decoder runs before the sound is right again after a jump.
    private static let settleUs: Int64 = 1_000_000

    /// With `jumpingTo`, packets that end well before it are counted but not decoded.
    func decode(into target: PcmSink, jumpingTo startUs: Int64 = 0, isCancelled: () -> Bool) throws -> DecodedPcm {
        var sink = target
        let decoder = try file.codec.makeDecoder()
        var packets = file.packets()
        var lead = decoder.leadFrames
        var position: Int64 = 0
        var streamStart: Int64?
        let settle = usToFrames(max(startUs - Self.settleUs, 0), decoder.sampleRate)
        while let packet = try packets.next() {
            if isCancelled() { throw CancellationError() }
            let length = settle > 0 ? decoder.frames(in: packet.data) : 0
            let decoded = settle > 0 && position + Int64(length) <= settle ? 0 : decoder.decode(packet.data)
            let frames = max(decoded, length)
            var end = max(frames - packet.dropFrames, 0)
            if let limit = packet.limitGranule { end = Int(min(max(limit - (streamStart ?? 0) - position, 0), Int64(end))) }
            position += Int64(frames)
            if streamStart == nil, let granule = packet.endGranule { streamStart = max(granule - position, 0) }
            let start = min(lead, end)
            lead -= start
            guard end > start else { continue }
            if decoded < frames {
                sink.skip(Int64(end - start))
                continue
            }
            let channels = decoder.channels
            let more = try decoder.samples.withUnsafeBufferPointer {
                try sink.accept(
                    UnsafeBufferPointer(rebasing: $0[(start * channels)..<(end * channels)]), sampleRate: decoder.sampleRate, channelCount: channels)
            }
            if !more { break }
        }
        return try sink.finish(decoderName: decoder.name)
    }
}
