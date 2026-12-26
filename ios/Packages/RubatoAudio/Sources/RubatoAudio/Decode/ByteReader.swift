import Foundation

/// Reads a mapped file. Every read is checked against the end, so a damaged file throws instead of crashing.
struct ByteReader {
    let data: Data
    private(set) var position: Int
    let end: Int

    init(_ data: Data) {
        self.data = data
        position = data.startIndex
        end = data.endIndex
    }

    private init(_ data: Data, _ start: Int, _ end: Int) {
        self.data = data
        position = start
        self.end = end
    }

    var remaining: Int { end - position }
    var isAtEnd: Bool { position >= end }

    mutating func byte() throws -> UInt8 {
        try need(1)
        defer { position += 1 }
        return data[position]
    }

    mutating func bytes(_ count: Int) throws -> Data {
        try need(count)
        defer { position += count }
        return data[position..<(position + count)]
    }

    /// The next `count` bytes as a reader of their own.
    mutating func part(_ count: Int) throws -> ByteReader {
        try need(count)
        defer { position += count }
        return ByteReader(data, position, position + count)
    }

    mutating func skip(_ count: Int) throws {
        try need(count)
        position += count
    }

    mutating func seek(_ to: Int) throws {
        guard to >= data.startIndex, to <= end else { throw AudioDecodeException("damaged file") }
        position = to
    }

    mutating func big(_ count: Int) throws -> UInt64 { try bytes(count).reduce(0) { $0 << 8 | UInt64($1) } }
    mutating func little(_ count: Int) throws -> UInt64 { try bytes(count).reversed().reduce(0) { $0 << 8 | UInt64($1) } }

    private func need(_ count: Int) throws {
        guard count >= 0, count <= remaining else { throw AudioDecodeException("file ends too early") }
    }
}

extension Data {
    func starts(with text: String) -> Bool { starts(with: Array(text.utf8)) }
}
