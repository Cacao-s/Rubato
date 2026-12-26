import Foundation

/// The first Opus or Vorbis track of a WebM file.
struct WebmFile: PacketFile {
    private enum Id {
        static let segment: UInt64 = 0x1853_8067
        static let info: UInt64 = 0x1549_A966
        static let timecodeScale: UInt64 = 0x2AD7B1
        static let duration: UInt64 = 0x4489
        static let title: UInt64 = 0x7BA9
        static let tracks: UInt64 = 0x1654_AE6B
        static let trackEntry: UInt64 = 0xAE
        static let trackNumber: UInt64 = 0xD7
        static let trackType: UInt64 = 0x83
        static let codecId: UInt64 = 0x86
        static let codecPrivate: UInt64 = 0x63A2
        static let contentEncodings: UInt64 = 0x6D80
        static let tags: UInt64 = 0x1254_C367
        static let tag: UInt64 = 0x7373
        static let simpleTag: UInt64 = 0x67C8
        static let tagName: UInt64 = 0x45A3
        static let tagString: UInt64 = 0x4487
        static let cluster: UInt64 = 0x1F43_B675
        static let timecode: UInt64 = 0xE7
        static let simpleBlock: UInt64 = 0xA3
        static let blockGroup: UInt64 = 0xA0
        static let block: UInt64 = 0xA1
        static let discardPadding: UInt64 = 0x75A2
    }

    private static let audioTrack: UInt64 = 2
    private static let maxDurationMs = 1e12

    let codec: PacketCodec
    private(set) var tags = PacketTags()
    private let data: Data
    private let track: UInt64
    private let audioStart: Int
    private var timecodeScale: UInt64 = 1_000_000
    private var duration: Double?
    private let isAlone: Bool

    init(_ data: Data) throws {
        self.data = data
        var reader = ByteReader(data)
        var found: Track?
        var audioStart: Int?
        var infoTitle: String?
        while !reader.isAtEnd {
            let start = reader.position
            guard let element = try? reader.element() else { break }
            if element.id == Id.segment { continue }
            if element.id == Id.cluster, audioStart == nil { audioStart = start }
            guard let size = element.size else { continue }
            guard var body = try? reader.part(size) else { break }
            switch element.id {
            case Id.info: (timecodeScale, duration, infoTitle) = try Self.info(&body)
            case Id.tracks: found = try Self.track(&body)
            case Id.tags: try Self.tags(&body, into: &tags)
            default: continue
            }
        }
        guard let found else { throw AudioDecodeException("no audio track") }
        codec = try found.codec()
        track = found.number
        isAlone = found.isAlone
        self.audioStart = audioStart ?? data.endIndex
        tags.title = tags.title ?? infoTitle
    }

    func packets() -> any PacketReader { Packets(self) }

    func durationMs() throws -> Int64 {
        if isAlone, let duration, duration.isFinite, duration > 0 { return milliseconds(duration) }
        var packets = Packets(self)
        var first: Int64?
        var end: Int64 = 0
        while try packets.next() != nil {
            first = first ?? packets.timecode
            end = max(end, packets.timecode)
        }
        return milliseconds(Double(end) - Double(first ?? 0))
    }

    private func milliseconds(_ ticks: Double) -> Int64 { Int64(min(max(ticks * Double(timecodeScale) / 1_000_000, 0), Self.maxDurationMs)) }

    private static func info(_ reader: inout ByteReader) throws -> (scale: UInt64, duration: Double?, title: String?) {
        var scale: UInt64 = 1_000_000
        var duration: Double?
        var title: String?
        try reader.children { id, body in
            switch id {
            case Id.timecodeScale: scale = try body.unsigned()
            case Id.duration: duration = try body.float()
            case Id.title: title = try body.text()
            default: break
            }
        }
        return (scale, duration, title)
    }

    private struct Track {
        var number: UInt64 = 0
        var type: UInt64 = 0
        var codecId = ""
        var codecPrivate = Data()
        var isEncoded = false
        var isAlone = true

        func codec() throws -> PacketCodec {
            guard !isEncoded else { throw UnsupportedAudioException("encrypted or compressed track") }
            switch codecId {
            case "A_OPUS": return try PacketCodec(.opus, headers: [codecPrivate])
            case "A_VORBIS": return try PacketCodec(.vorbis, headers: try Self.unlaced(codecPrivate))
            default: throw UnsupportedAudioException("codec \(codecId)")
            }
        }

        private static func unlaced(_ data: Data) throws -> [Data] {
            var reader = ByteReader(data)
            guard try reader.byte() == 2 else { throw AudioDecodeException("damaged Vorbis headers") }
            let sizes = [try reader.xiphSize(), try reader.xiphSize()]
            return [try reader.bytes(sizes[0]), try reader.bytes(sizes[1]), try reader.bytes(reader.remaining)]
        }
    }

    private static func track(_ reader: inout ByteReader) throws -> Track? {
        var tracks: [Track] = []
        var count = 0
        try reader.children { id, body in
            guard id == Id.trackEntry else { return }
            var track = Track()
            try body.children { id, body in
                switch id {
                case Id.trackNumber: track.number = try body.unsigned()
                case Id.trackType: track.type = try body.unsigned()
                case Id.codecId: track.codecId = try body.text() ?? ""
                case Id.codecPrivate: track.codecPrivate = try body.bytes(body.remaining)
                case Id.contentEncodings: track.isEncoded = true
                default: break
                }
            }
            count += 1
            if track.type == audioTrack { tracks.append(track) }
        }
        var found = tracks.first { (try? $0.codec()) != nil } ?? tracks.first
        found?.isAlone = count == 1
        return found
    }

    private static func tags(_ reader: inout ByteReader, into tags: inout PacketTags) throws {
        try reader.children { id, body in
            guard id == Id.tag else { return }
            try body.children { id, body in
                guard id == Id.simpleTag else { return }
                var name = ""
                var value: String?
                try body.children { id, body in
                    if id == Id.tagName { name = try body.text() ?? "" }
                    if id == Id.tagString { value = try body.text() }
                }
                switch name.uppercased() {
                case "TITLE": tags.title = tags.title ?? value
                case "ARTIST": tags.artist = tags.artist ?? value
                default: break
                }
            }
        }
    }

    struct Packets: PacketReader {
        private var reader: ByteReader
        private let track: UInt64
        private let nanosToFrames: Double
        private var ready: ArraySlice<AudioPacket> = []
        private var clusterTime: Int64 = 0
        private(set) var timecode: Int64 = 0

        init(_ file: WebmFile) {
            reader = ByteReader(file.data)
            try? reader.seek(file.audioStart)
            track = file.track
            nanosToFrames = Double((try? file.codec.makeDecoder().sampleRate) ?? 0) / 1_000_000_000
        }

        mutating func next() throws -> AudioPacket? {
            while ready.isEmpty {
                guard !reader.isAtEnd, let element = try? reader.element() else { return nil }
                if element.id == Id.cluster || element.id == Id.segment { continue }
                guard let size = element.size, var body = try? reader.part(size) else { return nil }
                switch element.id {
                case Id.timecode: clusterTime = Int64(truncatingIfNeeded: try body.unsigned())
                case Id.simpleBlock: try unpack(&body)
                case Id.blockGroup: try unpackGroup(&body)
                default: continue
                }
            }
            return ready.removeFirst()
        }

        private mutating func unpackGroup(_ group: inout ByteReader) throws {
            var block: ByteReader?
            var discard: Int64 = 0
            try group.children { id, body in
                if id == Id.block { block = body }
                if id == Id.discardPadding { discard = try body.signed() }
            }
            guard var block else { return }
            try unpack(&block)
            guard discard > 0, let last = ready.indices.last else { return }
            ready[last].dropFrames = Int((Double(discard) * nanosToFrames).rounded())
        }

        private mutating func unpack(_ block: inout ByteReader) throws {
            guard try block.vint() == track else { return }
            timecode = clusterTime &+ Int64(Int16(bitPattern: UInt16(try block.big(2))))
            let lacing = try block.byte() >> 1 & 3
            if lacing == 0 {
                ready = [AudioPacket(data: try block.bytes(block.remaining))]
                return
            }
            let count = Int(try block.byte()) + 1
            var sizes: [Int] = []
            switch lacing {
            case 1: for _ in 1..<count { sizes.append(try block.xiphSize()) }
            case 2: sizes = [Int](repeating: block.remaining / count, count: count - 1)
            default:
                var size = 0
                for i in 1..<count {
                    size = i == 1 ? Int(clamping: try block.vint()) : size &+ (try block.signedVint())
                    sizes.append(size)
                }
            }
            ready = ArraySlice(try sizes.map { AudioPacket(data: try block.bytes($0)) } + [AudioPacket(data: try block.bytes(block.remaining))])
        }
    }
}

extension ByteReader {
    fileprivate mutating func element() throws -> (id: UInt64, size: Int?) {
        let first = try byte()
        let extra = first.leadingZeroBitCount
        guard extra < 4 else { throw AudioDecodeException("damaged file") }
        let id = try UInt64(first) << (8 * UInt64(extra)) | big(extra)
        let lead = data[position < end ? position : data.startIndex]
        let size = try vint()
        let isUnknown = size == (UInt64(1) << (7 * UInt64(lead.leadingZeroBitCount + 1))) - 1
        return (id, isUnknown ? nil : Int(clamping: size))
    }

    fileprivate mutating func vint() throws -> UInt64 {
        let first = try byte()
        let extra = first.leadingZeroBitCount
        guard extra < 8 else { throw AudioDecodeException("damaged file") }
        return try UInt64(first & (0x7F >> UInt8(extra))) << (8 * UInt64(extra)) | big(extra)
    }

    fileprivate mutating func signedVint() throws -> Int {
        let start = position
        let value = try vint()
        return Int(value) - ((1 << (7 * (position - start) - 1)) - 1)
    }

    fileprivate mutating func xiphSize() throws -> Int {
        var size = 0
        while true {
            let part = try byte()
            size += Int(part)
            if part < 255 { return size }
        }
    }

    fileprivate mutating func children(_ each: (UInt64, inout ByteReader) throws -> Void) throws {
        while !isAtEnd {
            let element = try element()
            guard let size = element.size else { throw AudioDecodeException("damaged file") }
            var body = try part(size)
            try each(element.id, &body)
        }
    }

    fileprivate mutating func unsigned() throws -> UInt64 { try big(min(remaining, 8)) }

    fileprivate mutating func signed() throws -> Int64 {
        let bits = min(remaining, 8) * 8
        guard bits > 0 else { return 0 }
        return Int64(bitPattern: try big(bits / 8) << UInt64(64 - bits)) >> Int64(64 - bits)
    }

    fileprivate mutating func float() throws -> Double? {
        switch remaining {
        case 4: Double(Float(bitPattern: UInt32(try big(4))))
        case 8: Double(bitPattern: try big(8))
        default: nil
        }
    }

    fileprivate mutating func text() throws -> String? {
        String(decoding: try bytes(remaining).prefix { $0 != 0 }, as: UTF8.self).trimmedOrNil
    }
}
