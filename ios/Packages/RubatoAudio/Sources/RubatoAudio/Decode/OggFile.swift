import Foundation

/// The first Opus or Vorbis stream of an Ogg file.
struct OggFile: PacketFile {
    private static let magic = Data("OggS".utf8)

    let codec: PacketCodec
    let tags: PacketTags
    private let data: Data
    private let serial: UInt32
    private let audioStart: Int
    private let lastGranule: Int64?

    init(_ data: Data) throws {
        self.data = data
        var pages = Pages(data)
        var kinds: [UInt32: PacketCodec.Kind] = [:]
        while let page = pages.next(), page.isFirst {
            if kinds.isEmpty, let kind = PacketCodec.Kind(firstPacket: page.body) { kinds[page.serial] = kind }
        }
        guard let (serial, kind) = kinds.first else { throw UnsupportedAudioException("no Opus or Vorbis stream") }
        var packets = Packets(data, serial: serial)
        var headers: [Data] = []
        while headers.count < kind.headerCount {
            guard let packet = try packets.next() else { throw AudioDecodeException("headers are missing") }
            headers.append(packet.data)
        }
        self.serial = serial
        codec = try PacketCodec(kind, headers: headers)
        tags = PacketTags(XiphComments(headers[1].dropFirst(kind.commentPrefix)))
        audioStart = packets.nextPageStart
        lastGranule = Self.lastGranule(data, serial)
    }

    func packets() -> any PacketReader { Packets(data, serial: serial, from: audioStart) }

    func durationMs() throws -> Int64 {
        guard let lastGranule else { return 0 }
        let decoder = try codec.makeDecoder()
        var packets = packets()
        var decoded: Int64 = 0
        while let packet = try packets.next() {
            decoded += Int64(decoder.decode(packet.data))
            guard let granule = packet.endGranule else { continue }
            let start = packet.isLastPage ? 0 : max(granule - decoded, 0)
            return max(lastGranule - start - Int64(decoder.leadFrames), 0) * 1000 / Int64(decoder.sampleRate)
        }
        return 0
    }

    private static func lastGranule(_ data: Data, _ serial: UInt32) -> Int64? {
        var end = data.endIndex
        while let found = data.range(of: magic, options: .backwards, in: data.startIndex..<end) {
            if let page = Page(data, at: found.lowerBound), page.serial == serial, page.granule >= 0 { return page.granule }
            end = found.lowerBound
        }
        return nil
    }

    struct Page {
        private static let maxGranule: Int64 = 1 << 48

        let serial: UInt32
        let granule: Int64
        let isContinued: Bool
        let isFirst: Bool
        let isLast: Bool
        let lacing: Data
        let body: Data
        let end: Int

        init?(_ data: Data, at start: Int) {
            var reader = ByteReader(data)
            do {
                try reader.seek(start)
                guard try reader.bytes(4) == magic, try reader.byte() == 0 else { return nil }
                let flags = try reader.byte()
                isContinued = flags & 1 != 0
                isFirst = flags & 2 != 0
                isLast = flags & 4 != 0
                granule = try Int64(bitPattern: reader.little(8)).within(Self.maxGranule)
                serial = UInt32(try reader.little(4))
                try reader.skip(8)
                lacing = try reader.bytes(Int(reader.byte()))
                body = try reader.bytes(lacing.reduce(0) { $0 + Int($1) })
                end = reader.position
            } catch {
                return nil
            }
        }
    }

    private struct Pages {
        let data: Data
        private(set) var position: Int

        init(_ data: Data, from position: Int? = nil) {
            self.data = data
            self.position = position ?? data.startIndex
        }

        mutating func next() -> Page? {
            while let found = data.range(of: magic, in: position..<data.endIndex) {
                if let page = Page(data, at: found.lowerBound) {
                    position = page.end
                    return page
                }
                position = found.upperBound
            }
            return nil
        }
    }

    struct Packets: PacketReader {
        private var pages: Pages
        private let serial: UInt32
        private var ready: ArraySlice<AudioPacket> = []
        private var partial: Data?

        init(_ data: Data, serial: UInt32, from position: Int? = nil) {
            pages = Pages(data, from: position)
            self.serial = serial
        }

        var nextPageStart: Int { pages.position }

        mutating func next() throws -> AudioPacket? {
            while ready.isEmpty {
                guard let page = pages.next() else { return nil }
                if page.serial == serial { unpack(page) }
            }
            return ready.removeFirst()
        }

        private mutating func unpack(_ page: Page) {
            var packets: [AudioPacket] = []
            var start = page.body.startIndex
            var end = start
            var carried = page.isContinued ? partial : Data()
            partial = nil
            for size in page.lacing {
                end += Int(size)
                if size == 255 { continue }
                if let head = carried { packets.append(AudioPacket(data: head.isEmpty ? page.body[start..<end] : head + page.body[start..<end])) }
                carried = Data()
                start = end
            }
            if page.lacing.last == 255 { partial = carried.map { $0 + page.body[start..<end] } }
            if page.granule >= 0, let last = packets.indices.last {
                packets[last].endGranule = page.granule
                if page.isLast { for i in packets.indices { packets[i].limitGranule = page.granule } }
            }
            ready = packets[...]
        }
    }
}

extension Int64 {
    /// -1, which means "not said here", for a value no real file has.
    fileprivate func within(_ limit: Int64) -> Int64 { (0...limit).contains(self) ? self : -1 }
}
