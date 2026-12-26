import Foundation

/// The tags of Ogg and FLAC files: `NAME=value` lines, with the cover as a base64 FLAC picture.
struct XiphComments {
    private static let frontCover: UInt64 = 3

    private(set) var title: String?
    private(set) var artist: String?
    private(set) var artwork: Data?
    private var hasFrontCover = false

    init(_ packet: Data) {
        var reader = ByteReader(packet)
        try? read(&reader)
    }

    /// Nil when the file is not FLAC.
    init?(flac file: Data) {
        var reader = ByteReader(file)
        guard (try? reader.bytes(4).starts(with: "fLaC")) == true else { return nil }
        try? readBlocks(&reader)
    }

    private mutating func readBlocks(_ reader: inout ByteReader) throws {
        while true {
            let kind = try reader.byte()
            var body = try reader.part(Int(reader.big(3)))
            switch kind & 0x7F {
            case 4: try? read(&body)
            case 6: (try? Self.picture(&body)).map { use($0) }
            default: break
            }
            if kind & 0x80 != 0 { return }
        }
    }

    private mutating func use(_ picture: (type: UInt64, image: Data)) {
        if artwork != nil && (hasFrontCover || picture.type != Self.frontCover) { return }
        hasFrontCover = picture.type == Self.frontCover
        artwork = picture.image
    }

    private mutating func read(_ reader: inout ByteReader) throws {
        try reader.skip(Int(reader.little(4)))
        for _ in 0..<(try reader.little(4)) {
            let entry = try reader.bytes(Int(reader.little(4)))
            guard let equals = entry.firstIndex(of: UInt8(ascii: "=")) else { continue }
            let value = entry[(equals + 1)...]
            switch String(decoding: entry[..<equals], as: UTF8.self).uppercased() {
            case "TITLE": title = title ?? Self.text(value)
            case "ARTIST": artist = artist ?? Self.text(value)
            case "METADATA_BLOCK_PICTURE":
                guard let block = Data(base64Encoded: value, options: .ignoreUnknownCharacters) else { continue }
                var reader = ByteReader(block)
                (try? Self.picture(&reader)).map { use($0) }
            default: continue
            }
        }
    }

    private static func text(_ value: Data) -> String? { String(decoding: value, as: UTF8.self).trimmedOrNil }

    private static func picture(_ reader: inout ByteReader) throws -> (type: UInt64, image: Data) {
        let type = try reader.big(4)
        try reader.skip(Int(reader.big(4)))
        try reader.skip(Int(reader.big(4)))
        try reader.skip(16)
        return (type, Data(try reader.bytes(Int(reader.big(4)))))
    }
}

extension String {
    var trimmedOrNil: String? {
        let text = trimmingCharacters(in: .whitespacesAndNewlines)
        return text.isEmpty ? nil : text
    }
}
