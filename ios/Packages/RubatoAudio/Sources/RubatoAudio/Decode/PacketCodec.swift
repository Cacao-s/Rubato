import COpus
import CVorbis
import Foundation
import RubatoCore

/// What it takes to decode one Opus or Vorbis stream.
enum PacketCodec: Sendable {
    case opus(OpusHead)
    case vorbis(headers: [Data])

    enum Kind {
        case opus
        case vorbis

        init?(firstPacket: Data) {
            if firstPacket.starts(with: "OpusHead") {
                self = .opus
            } else if firstPacket.starts(with: "\u{1}vorbis") {
                self = .vorbis
            } else {
                return nil
            }
        }

        var headerCount: Int { self == .opus ? 2 : 3 }
        var commentPrefix: Int { self == .opus ? 8 : 7 }
    }

    init(_ kind: Kind, headers: [Data]) throws {
        switch kind {
        case .opus: self = .opus(try OpusHead(headers[0]))
        case .vorbis: self = .vorbis(headers: headers)
        }
    }

    func makeDecoder() throws -> any PacketDecoder {
        switch self {
        case .opus(let head): try OpusPacketDecoder(head)
        case .vorbis(let headers): try VorbisPacketDecoder(headers)
        }
    }
}

protocol PacketDecoder: AnyObject {
    var name: String { get }
    var sampleRate: Int { get }
    /// Of `samples`: 1 or 2.
    var channels: Int { get }
    /// Frames the encoder put before the song.
    var leadFrames: Int { get }
    var samples: [Int16] { get }
    /// Returns how many frames of `samples` the packet filled.
    func decode(_ packet: Data) -> Int
    /// How many frames the packet stands for, to jump over it.
    func frames(in packet: Data) -> Int
}

struct OpusHead: Sendable {
    let channels: Int
    let preSkip: Int
    let gain: Int32
    let streams: Int32
    let coupled: Int32
    let mapping: [UInt8]

    init(_ packet: Data) throws {
        var reader = ByteReader(packet)
        guard try reader.bytes(8).starts(with: "OpusHead"), try reader.byte() < 16 else { throw UnsupportedAudioException("Opus version") }
        channels = Int(try reader.byte())
        preSkip = Int(try reader.little(2))
        try reader.skip(4)
        gain = Int32(Int16(bitPattern: UInt16(try reader.little(2))))
        switch (try reader.byte(), channels) {
        case (0, 1...2):
            streams = 1
            coupled = Int32(channels - 1)
            mapping = [0, 1]
        case (1, 1...8):
            streams = Int32(try reader.byte())
            coupled = Int32(try reader.byte())
            mapping = [UInt8](try reader.bytes(channels))
        default: throw UnsupportedAudioException("Opus channel mapping")
        }
    }
}

final class OpusPacketDecoder: PacketDecoder {
    private static let maxFrames = 5_760

    let name = "libopus"
    let sampleRate = 48_000
    let channels: Int
    let leadFrames: Int
    private(set) var samples: [Int16]
    private let decoder: OpaquePointer
    private let downmix: Downmix?
    private var raw: [Int16]
    private var lastFrames = 960

    init(_ head: OpusHead) throws {
        var error: Int32 = 0
        guard let decoder = opus_multistream_decoder_create(48_000, Int32(head.channels), head.streams, head.coupled, head.mapping, &error)
        else { throw AudioDecodeException("damaged Opus header: \(error)") }
        self.decoder = decoder
        rubato_opus_set_gain(decoder, head.gain)
        leadFrames = head.preSkip
        downmix = head.channels > 2 ? Downmix(channels: head.channels) : nil
        channels = min(head.channels, 2)
        raw = [Int16](repeating: 0, count: Self.maxFrames * head.channels)
        samples = downmix == nil ? [] : [Int16](repeating: 0, count: Self.maxFrames * 2)
    }

    deinit { opus_multistream_decoder_destroy(decoder) }

    func decode(_ packet: Data) -> Int {
        var frames = packet.withUnsafeBytes {
            opus_multistream_decode(decoder, $0.bindMemory(to: UInt8.self).baseAddress, Int32($0.count), &raw, Int32(Self.maxFrames), 0)
        }
        if frames <= 0 { frames = opus_multistream_decode(decoder, nil, 0, &raw, Int32(lastFrames), 0) }
        guard frames > 0 else { return 0 }
        lastFrames = Int(frames)
        if let downmix { downmix.apply(raw, frames: Int(frames), into: &samples) } else { samples = raw }
        return Int(frames)
    }

    func frames(in packet: Data) -> Int {
        packet.withUnsafeBytes { bytes in
            guard let start = bytes.bindMemory(to: UInt8.self).baseAddress, bytes.count > 0 else { return 0 }
            return max(Int(opus_packet_get_nb_samples(start, Int32(bytes.count), Int32(sampleRate))), 0)
        }
    }
}

final class VorbisPacketDecoder: PacketDecoder {
    let name = "libvorbis"
    let sampleRate: Int
    let channels: Int
    let leadFrames = 0
    private(set) var samples: [Int16] = []
    private let state: VorbisState
    private let downmix: Downmix?
    private var lastBlock = 0

    init(_ headers: [Data]) throws {
        state = try VorbisState(headers)
        sampleRate = state.info.pointee.rate
        let sourceChannels = Int(state.info.pointee.channels)
        guard (8_000...192_000).contains(sampleRate), (1...8).contains(sourceChannels) else { throw UnsupportedAudioException("Vorbis layout") }
        downmix = sourceChannels > 2 ? Downmix(channels: sourceChannels) : nil
        channels = min(sourceChannels, 2)
    }

    func decode(_ packet: Data) -> Int {
        guard state.synthesize(packet) else { return 0 }
        var total = 0
        var pcm: UnsafeMutablePointer<UnsafeMutablePointer<Float>?>?
        while case let frames = Int(vorbis_synthesis_pcmout(state.dsp, &pcm)), frames > 0, let pcm {
            let needed = (total + frames) * channels
            if samples.count < needed { samples += [Int16](repeating: 0, count: needed - samples.count) }
            samples.withUnsafeMutableBufferPointer { out in
                if let downmix {
                    downmix.apply(pcm, frames: frames, into: out.baseAddress! + total * 2)
                } else {
                    for channel in 0..<channels {
                        let source = pcm[channel]!
                        for i in 0..<frames { out[(total + i) * channels + channel] = floatToPcm16(source[i]) }
                    }
                }
            }
            vorbis_synthesis_read(state.dsp, Int32(frames))
            total += frames
        }
        return total
    }

    /// Two blocks overlap: a packet completes a quarter of the one before and a quarter of its own.
    func frames(in packet: Data) -> Int {
        let block = state.blockSize(packet)
        guard block > 0 else { return 0 }
        defer { lastBlock = block }
        return lastBlock == 0 ? 0 : (lastBlock + block) / 4
    }
}

/// Owns the C structs, whose addresses must not change.
private final class VorbisState {
    let info = UnsafeMutablePointer<vorbis_info>.allocate(capacity: 1)
    let dsp = UnsafeMutablePointer<vorbis_dsp_state>.allocate(capacity: 1)
    private let comment = UnsafeMutablePointer<vorbis_comment>.allocate(capacity: 1)
    private let block = UnsafeMutablePointer<vorbis_block>.allocate(capacity: 1)
    private var isReady = false

    init(_ headers: [Data]) throws {
        vorbis_info_init(info)
        vorbis_comment_init(comment)
        for (i, header) in headers.enumerated() {
            let status = Self.packet(header, isFirst: i == 0) { vorbis_synthesis_headerin(info, comment, $0) }
            guard status == 0 else { throw AudioDecodeException("damaged Vorbis header: \(status)") }
        }
        guard vorbis_synthesis_init(dsp, info) == 0 else { throw AudioDecodeException("damaged Vorbis header") }
        vorbis_block_init(dsp, block)
        isReady = true
    }

    deinit {
        if isReady {
            vorbis_block_clear(block)
            vorbis_dsp_clear(dsp)
        }
        vorbis_comment_clear(comment)
        vorbis_info_clear(info)
        block.deallocate()
        comment.deallocate()
        dsp.deallocate()
        info.deallocate()
    }

    func synthesize(_ data: Data) -> Bool {
        Self.packet(data, isFirst: false) { vorbis_synthesis(block, $0) } == 0 && vorbis_synthesis_blockin(dsp, block) == 0
    }

    func blockSize(_ data: Data) -> Int {
        var size = 0
        _ = Self.packet(data, isFirst: false) {
            size = Int(vorbis_packet_blocksize(info, $0))
            return 0
        }
        return size
    }

    private static func packet(_ data: Data, isFirst: Bool, _ body: (UnsafeMutablePointer<ogg_packet>) -> Int32) -> Int32 {
        data.withUnsafeBytes { bytes in
            var packet = ogg_packet()
            packet.packet = UnsafeMutablePointer(mutating: bytes.bindMemory(to: UInt8.self).baseAddress)
            packet.bytes = bytes.count
            packet.b_o_s = isFirst ? 1 : 0
            return body(&packet)
        }
    }
}

/// Folds 3 to 8 channels in Vorbis order into stereo, with the weights of RFC 7845 section 5.1.1.5.
struct Downmix: Sendable {
    private static let front: (Float, Float) = (1, 0)
    private static let center: (Float, Float) = (0.707107, 0.707107)
    private static let side: (Float, Float) = (0.866025, 0.5)

    private let weights: [(left: Float, right: Float)]

    init(channels: Int) {
        let (front, center, side) = (Self.front, Self.center, Self.side)
        func flipped(_ pair: (Float, Float)) -> (Float, Float) { (pair.1, pair.0) }
        let layout: [(Float, Float)] =
            switch channels {
            case 3: [front, center, flipped(front)]
            case 4: [front, flipped(front), side, flipped(side)]
            case 5: [front, center, flipped(front), side, flipped(side)]
            case 6: [front, center, flipped(front), side, flipped(side), center]
            case 7: [front, center, flipped(front), side, flipped(side), (0.612372, 0.612372), center]
            default: [front, center, flipped(front), side, flipped(side), side, flipped(side), center]
            }
        let scale = (channels > 4 ? 2 : 1) / layout.reduce(0) { $0 + $1.0 }
        weights = layout.map { ($0.0 * scale, $0.1 * scale) }
    }

    func apply(_ samples: [Int16], frames: Int, into out: inout [Int16]) {
        for frame in 0..<frames {
            var left: Float = 0
            var right: Float = 0
            for (channel, weight) in weights.enumerated() {
                let value = Float(samples[frame * weights.count + channel]) / 32_767
                left += value * weight.left
                right += value * weight.right
            }
            out[frame * 2] = floatToPcm16(left)
            out[frame * 2 + 1] = floatToPcm16(right)
        }
    }

    func apply(_ pcm: UnsafeMutablePointer<UnsafeMutablePointer<Float>?>, frames: Int, into out: UnsafeMutablePointer<Int16>) {
        for frame in 0..<frames {
            var left: Float = 0
            var right: Float = 0
            for (channel, weight) in weights.enumerated() {
                let value = pcm[channel]![frame]
                left += value * weight.left
                right += value * weight.right
            }
            out[frame * 2] = floatToPcm16(left)
            out[frame * 2 + 1] = floatToPcm16(right)
        }
    }
}
