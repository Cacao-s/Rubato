import Foundation
import RubatoCore
import Testing

@testable import RubatoAudio

@Suite(.timeLimit(.minutes(2)))
struct PacketSongTests {
    private let decoder = AudioFileDecoder()

    @Test(arguments: [0, 1, 2, 3])
    func everyKindOfLacingGivesTheSameSong(_ lacing: UInt8) async throws {
        let opus = try OpusPackets("48000.opus")
        let url = try temporaryFile("laced.webm", opus.webm(lacing: lacing, duration: 2_000))
        let laced = try await decoder.decode(source: .contentUri(url), startUs: 0, endUs: 1_900_000)
        let plain = try await decoder.decode(source: Files.fixture("48000.opus"), startUs: 0, endUs: 1_900_000)
        #expect(laced.samples == plain.samples)
    }

    @Test func lengthComesFromTheBlocksWhenTheHeaderHasNone() async throws {
        let url = try temporaryFile("recorded.webm", OpusPackets("48000.opus").webm(lacing: 0, duration: nil))
        #expect(abs(try await SongTags.load(.contentUri(url)).durationMs - 2_000) < 60)
    }

    @Test(arguments: ["A_AAC", "V_VP8", "A_OPUS/ENC"])
    func otherCodecsAreUnsupported(_ codec: String) async throws {
        let url = try temporaryFile("other.webm", OpusPackets("48000.opus").webm(lacing: 0, duration: 2_000, codec: codec))
        await #expect(throws: UnsupportedAudioException.self) { try await SongTags.load(.contentUri(url)) }
        await #expect(throws: UnsupportedAudioException.self) {
            try await decoder.decode(source: .contentUri(url), startUs: 0, endUs: 1_000_000)
        }
    }

    @Test func aStreamRecordedFromTheMiddleStartsAtZero() async throws {
        let whole = try [UInt8](Data(contentsOf: Files.fixtures.appendingPathComponent("48000.opus")))
        var shifted = whole
        for page in Ogg.pageStarts(whole) where Ogg.granule(whole, page) > 0 { Ogg.setGranule(&shifted, page, Ogg.granule(whole, page) + 4_800_000) }
        let url = try temporaryFile("middle.opus", Data(shifted))
        let tags = try await SongTags.load(.contentUri(url))
        let plain = try await SongTags.load(Files.fixture("48000.opus"))
        #expect(tags.durationMs == plain.durationMs)
        let pcm = try await decoder.decode(source: .contentUri(url), startUs: 0, endUs: 9_000_000)
        #expect(pcm.samples == (try await decoder.decode(source: Files.fixture("48000.opus"), startUs: 0, endUs: 9_000_000)).samples)
    }

    @Test(arguments: [Int64.max, Int64.min, 1 << 62])
    func absurdOggPositionsDoNotCrash(_ position: Int64) async throws {
        var bytes = try [UInt8](Data(contentsOf: Files.fixtures.appendingPathComponent("48000.opus")))
        for page in Ogg.pageStarts(bytes) where Ogg.granule(bytes, page) > 0 { Ogg.setGranule(&bytes, page, position) }
        let url = try temporaryFile("absurd.opus", Data(bytes))
        await #expect(throws: AudioDecodeException.self) { try await SongTags.load(.contentUri(url)) }
        #expect(try await decoder.decode(source: .contentUri(url), startUs: 0, endUs: 1_000_000).frameCount == 48_000)
    }

    @Test(arguments: [1e300, -.infinity, .nan])
    func absurdWebmLengthsDoNotCrash(_ duration: Double) async throws {
        let url = try temporaryFile("absurd.webm", OpusPackets("48000.opus").webm(lacing: 0, duration: duration))
        #expect((0...1_000_000_000_000).contains(try await SongTags.load(.contentUri(url)).durationMs))
        #expect(try await decoder.decode(source: .contentUri(url), startUs: 0, endUs: 1_000_000).frameCount == 48_000)
    }

    @Test(arguments: ["48000.opus", "44100.ogg", "48000_video.webm", "44100_vorbis.webm"])
    func halfADownloadPlaysUntilWhereItStops(_ file: String) async throws {
        let whole = try Data(contentsOf: Files.fixtures.appendingPathComponent(file))
        let url = try temporaryFile(file, whole.prefix(whole.count * 3 / 4))
        guard let pcm = try? await decoder.decode(source: .contentUri(url), startUs: 0, endUs: 2_000_000) else { return }
        #expect(pcm.frameCount <= pcm.sampleRate * 2)
    }

    /// A song can come from anywhere, so a damaged one must end in an error, never in a crash.
    @Test(arguments: ["48000.opus", "tagged.ogg", "48000_surround.opus", "48000_tagged.webm", "48000_live.webm", "44100_vorbis.webm", "tagged.flac"])
    func damagedFilesNeverCrash(_ file: String) async throws {
        let whole = try [UInt8](Data(contentsOf: Files.fixtures.appendingPathComponent(file)))
        var random = SplitMix(seed: 20_261_226)
        let rounds = ProcessInfo.processInfo.environment["RUBATO_FUZZ_ROUNDS"].flatMap(Int.init) ?? 40
        for round in 0..<rounds {
            var bytes = whole
            let reach = round % 2 == 0 ? min(600, whole.count) : whole.count
            for _ in 0..<(1 + round % 8) { bytes[Int(random.next() % UInt64(reach))] = UInt8(truncatingIfNeeded: random.next()) }
            if round % 5 == 0 { bytes.removeLast(Int(random.next() % UInt64(bytes.count))) }
            let url = try temporaryFile("damaged", Data(bytes))
            _ = try? await SongTags.load(.contentUri(url))
            _ = try? await decoder.decode(source: .contentUri(url), startUs: 0, endUs: 2_500_000)
            try? FileManager.default.removeItem(at: url.deletingLastPathComponent())
        }
    }
}

private struct SplitMix {
    var state: UInt64
    init(seed: UInt64) { state = seed }

    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }
}

private enum Ogg {
    static func pageStarts(_ bytes: [UInt8]) -> [Int] {
        var starts: [Int] = []
        var at = 0
        while at + 27 <= bytes.count {
            starts.append(at)
            let segments = Int(bytes[at + 26])
            at += 27 + segments + bytes[(at + 27)..<(at + 27 + segments)].reduce(0) { $0 + Int($1) }
        }
        return starts
    }

    static func granule(_ bytes: [UInt8], _ page: Int) -> Int64 { (0..<8).reduce(0) { $0 | Int64(bytes[page + 6 + $1]) << (8 * Int64($1)) } }

    static func setGranule(_ bytes: inout [UInt8], _ page: Int, _ value: Int64) {
        for i in 0..<8 { bytes[page + 6 + i] = UInt8(truncatingIfNeeded: value >> (8 * Int64(i))) }
    }
}

/// The packets of an Opus file, wrapped into WebM by hand: ffmpeg writes no lacing.
private struct OpusPackets {
    let head: Data
    let packets: [Data]

    init(_ file: String) throws {
        let data = try Data(contentsOf: Files.fixtures.appendingPathComponent(file))
        var reader = try OggFile(data).packets()
        var packets: [Data] = []
        while let packet = try reader.next() { packets.append(Data(packet.data)) }
        self.packets = packets
        head = data[28..<47]
    }

    func webm(lacing: UInt8, duration: Double?, codec: String = "A_OPUS") -> Data {
        let isEncrypted = codec.hasSuffix("/ENC")
        var info = element(0x2AD7B1, uint(1_000_000))
        if let duration { info += element(0x4489, withUnsafeBytes(of: duration.bitPattern.bigEndian) { Data($0) }) }
        let track = element(0xD7, uint(1)) + element(0x83, uint(2)) + element(0x86, Data(codec.replacingOccurrences(of: "/ENC", with: "").utf8))
            + element(0x63A2, head) + (isEncrypted ? element(0x6D80, element(0x6240, Data())) : Data())
        var clusters = Data()
        let perBlock = lacing == 0 ? 1 : 3
        for start in stride(from: 0, to: packets.count, by: 25 / perBlock * perBlock) {
            var cluster = element(0xE7, uint(start * 20))
            for first in stride(from: start, to: min(start + 25 / perBlock * perBlock, packets.count), by: perBlock) {
                let group = Array(packets[first..<min(first + perBlock, packets.count)])
                cluster += element(0xA3, block(group, time: (first - start) * 20, lacing: lacing))
            }
            clusters += element(0x1F43_B675, cluster)
        }
        let segment = element(0x1549_A966, info) + element(0x1654_AE6B, element(0xAE, track)) + clusters
        return element(0x1A45_DFA3, element(0x4282, Data("webm".utf8))) + element(0x1853_8067, segment)
    }

    private func block(_ frames: [Data], time: Int, lacing requested: UInt8) -> Data {
        let sameSize = Set(frames.map(\.count)).count == 1
        let lacing = requested == 2 && !sameSize ? 1 : requested
        var out = Data([0x81, UInt8(time >> 8), UInt8(time & 0xFF), 0x80 | lacing << 1])
        if lacing > 0 {
            out.append(UInt8(frames.count - 1))
            switch lacing {
            case 1: for frame in frames.dropLast() { out += Data(repeating: 255, count: frame.count / 255) + [UInt8(frame.count % 255)] }
            case 3:
                for (i, frame) in frames.dropLast().enumerated() {
                    let value = i == 0 ? frame.count : frame.count - frames[i - 1].count + 8_191
                    out += [0x40 | UInt8(value >> 8), UInt8(value & 0xFF)]
                }
            default: break
            }
        }
        return frames.reduce(out, +)
    }

    private func uint(_ value: Int) -> Data { withUnsafeBytes(of: UInt64(value).bigEndian) { Data($0) } }

    private func element(_ id: UInt32, _ body: Data) -> Data {
        let idBytes = withUnsafeBytes(of: id.bigEndian) { Data($0) }.drop { $0 == 0 }
        return idBytes + [0x08] + withUnsafeBytes(of: UInt32(body.count).bigEndian) { Data($0) } + body
    }
}
