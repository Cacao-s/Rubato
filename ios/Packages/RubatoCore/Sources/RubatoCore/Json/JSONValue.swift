import Foundation

public enum JSONValue: Equatable, Sendable {
    case object(JSONObject)
    case array([JSONValue])
    case string(String)
    case number(String)
    case bool(Bool)
    case null

    public struct ParseError: Error {
        public let offset: Int
    }

    public static let maxDepth = 64

    public static func int(_ value: Int) -> JSONValue { .number(String(value)) }
    public static func long(_ value: Int64) -> JSONValue { .number(String(value)) }
    public static func double(_ value: Double) -> JSONValue { .number(javaString(value)) }
    public static func nullable(_ value: String?) -> JSONValue { value.map(JSONValue.string) ?? .null }

    public var objectValue: JSONObject? {
        if case .object(let o) = self { return o }
        return nil
    }

    public var arrayValue: [JSONValue]? {
        if case .array(let a) = self { return a }
        return nil
    }

    static func javaString(_ value: Double) -> String {
        let magnitude = abs(value)
        if magnitude == 0 || (magnitude >= 1e-3 && magnitude < 1e7) { return value.description }
        var digits = value.description
        var exponent = 0
        if let e = digits.firstIndex(of: "e") {
            exponent = Int(digits[digits.index(after: e)...]) ?? 0
            digits = String(digits[..<e])
        }
        let negative = digits.hasPrefix("-")
        if negative { digits.removeFirst() }
        let point = digits.firstIndex(of: ".").map { digits.distance(from: digits.startIndex, to: $0) } ?? digits.count
        var all = digits.filter { $0 != "." }
        let leading = all.prefix { $0 == "0" }.count
        all.removeFirst(leading)
        while all.hasSuffix("0") && all.count > 1 { all.removeLast() }
        exponent += point - leading - 1
        let fraction = all.count > 1 ? String(all.dropFirst()) : "0"
        return "\(negative ? "-" : "")\(all.prefix(1)).\(fraction)E\(exponent)"
    }

    public func encoded() -> String {
        var out = ""
        write(&out)
        return out
    }

    private func write(_ out: inout String) {
        switch self {
        case .object(let object):
            out += "{"
            for (i, entry) in object.entries.enumerated() {
                if i > 0 { out += "," }
                Self.writeString(entry.key, &out)
                out += ":"
                entry.value.write(&out)
            }
            out += "}"
        case .array(let items):
            out += "["
            for (i, item) in items.enumerated() {
                if i > 0 { out += "," }
                item.write(&out)
            }
            out += "]"
        case .string(let s): Self.writeString(s, &out)
        case .number(let n): out += n
        case .bool(let b): out += b ? "true" : "false"
        case .null: out += "null"
        }
    }

    private static func writeString(_ s: String, _ out: inout String) {
        out += "\""
        for scalar in s.unicodeScalars {
            switch scalar {
            case "\"": out += "\\\""
            case "\\": out += "\\\\"
            case "\u{8}": out += "\\b"
            case "\t": out += "\\t"
            case "\n": out += "\\n"
            case "\u{C}": out += "\\f"
            case "\r": out += "\\r"
            default:
                if scalar.value < 0x20 {
                    let hex = String(scalar.value, radix: 16)
                    out += "\\u" + String(repeating: "0", count: 4 - hex.count) + hex
                } else {
                    out.unicodeScalars.append(scalar)
                }
            }
        }
        out += "\""
    }

    public static func parse(_ text: String) throws -> JSONValue {
        var parser = JSONParser(bytes: Array(text.utf8))
        let value = try parser.document()
        parser.skipSpace()
        if parser.index < parser.bytes.count { throw parser.failure() }
        return value
    }
}

public struct JSONObject: Equatable, Sendable {
    public struct Entry: Equatable, Sendable {
        public var key: String
        public var value: JSONValue
    }

    public private(set) var entries: [Entry]
    private var positions: [String: Int]

    public init(_ pairs: [(String, JSONValue)] = []) {
        entries = []
        positions = [:]
        for (key, value) in pairs { self[key] = value }
    }

    public subscript(key: String) -> JSONValue? {
        get { positions[key].map { entries[$0].value } }
        set {
            if let position = positions[key] {
                if let newValue {
                    entries[position].value = newValue
                } else {
                    entries.remove(at: position)
                    positions = [:]
                    for (i, entry) in entries.enumerated() { positions[entry.key] = i }
                }
            } else if let newValue {
                positions[key] = entries.count
                entries.append(Entry(key: key, value: newValue))
            }
        }
    }

    public static func == (a: JSONObject, b: JSONObject) -> Bool { a.entries == b.entries }
}

private struct JSONParser {
    let bytes: [UInt8]
    var index = 0

    func failure() -> JSONValue.ParseError { JSONValue.ParseError(offset: index) }

    mutating func skipSpace() {
        while index < bytes.count, bytes[index] == 0x20 || bytes[index] == 0x0A || bytes[index] == 0x0D || bytes[index] == 0x09
        {
            index += 1
        }
    }

    mutating func peek() throws -> UInt8 {
        skipSpace()
        guard index < bytes.count else { throw failure() }
        return bytes[index]
    }

    mutating func expect(_ byte: UInt8) throws {
        guard try peek() == byte else { throw failure() }
        index += 1
    }

    private final class Container {
        let isObject: Bool
        var object = JSONObject()
        var items: [JSONValue] = []
        var key: String

        init(key: String? = nil) {
            isObject = key != nil
            self.key = key ?? ""
        }
    }

    mutating func document() throws -> JSONValue {
        var open: [Container] = []
        while true {
            var value: JSONValue
            switch try peek() {
            case UInt8(ascii: "{"):
                index += 1
                if try peek() != UInt8(ascii: "}") {
                    try push(Container(key: try key()), onto: &open)
                    continue
                }
                index += 1
                value = .object(JSONObject())
            case UInt8(ascii: "["):
                index += 1
                if try peek() != UInt8(ascii: "]") {
                    try push(Container(), onto: &open)
                    continue
                }
                index += 1
                value = .array([])
            default:
                value = try scalar()
            }
            while true {
                guard let container = open.last else { return value }
                if container.isObject {
                    container.object[container.key] = value
                } else {
                    container.items.append(value)
                }
                if try peek() == UInt8(ascii: ",") {
                    index += 1
                    if container.isObject { container.key = try key() }
                    break
                }
                try expect(UInt8(ascii: container.isObject ? "}" : "]"))
                open.removeLast()
                value = container.isObject ? .object(container.object) : .array(container.items)
            }
        }
    }

    private func push(_ container: Container, onto open: inout [Container]) throws {
        guard open.count < JSONValue.maxDepth else { throw failure() }
        open.append(container)
    }

    mutating func key() throws -> String {
        guard try peek() == UInt8(ascii: "\"") else { throw failure() }
        let key = try string()
        try expect(UInt8(ascii: ":"))
        return key
    }

    mutating func scalar() throws -> JSONValue {
        switch try peek() {
        case UInt8(ascii: "\""):
            return .string(try string())
        case UInt8(ascii: "t"):
            try literal("true")
            return .bool(true)
        case UInt8(ascii: "f"):
            try literal("false")
            return .bool(false)
        case UInt8(ascii: "n"):
            try literal("null")
            return .null
        default:
            return .number(try number())
        }
    }

    mutating func literal(_ word: String) throws {
        for byte in word.utf8 {
            guard index < bytes.count, bytes[index] == byte else { throw failure() }
            index += 1
        }
    }

    mutating func digits() throws {
        let start = index
        while index < bytes.count, bytes[index] >= 0x30, bytes[index] <= 0x39 { index += 1 }
        if index == start { throw failure() }
    }

    mutating func accept(_ characters: String) -> Bool {
        guard index < bytes.count, characters.utf8.contains(bytes[index]) else { return false }
        index += 1
        return true
    }

    mutating func number() throws -> String {
        let start = index
        _ = accept("-")
        if !accept("0") { try digits() }
        if accept(".") { try digits() }
        if accept("eE") {
            _ = accept("+-")
            try digits()
        }
        return String(decoding: bytes[start..<index], as: UTF8.self)
    }

    mutating func hex4() throws -> UInt32 {
        guard index + 4 <= bytes.count,
            let code = UInt32(String(decoding: bytes[index..<index + 4], as: UTF8.self), radix: 16)
        else { throw failure() }
        index += 4
        return code
    }

    mutating func string() throws -> String {
        index += 1
        var out: [UInt8] = []
        while index < bytes.count {
            let byte = bytes[index]
            index += 1
            if byte == UInt8(ascii: "\"") { return String(decoding: out, as: UTF8.self) }
            if byte != UInt8(ascii: "\\") {
                out.append(byte)
                continue
            }
            guard index < bytes.count else { break }
            let escape = bytes[index]
            index += 1
            switch escape {
            case UInt8(ascii: "\""), UInt8(ascii: "\\"), UInt8(ascii: "/"): out.append(escape)
            case UInt8(ascii: "b"): out.append(0x08)
            case UInt8(ascii: "f"): out.append(0x0C)
            case UInt8(ascii: "n"): out.append(0x0A)
            case UInt8(ascii: "r"): out.append(0x0D)
            case UInt8(ascii: "t"): out.append(0x09)
            case UInt8(ascii: "u"):
                var code = try hex4()
                if (0xD800..<0xDC00).contains(code), index + 6 <= bytes.count, bytes[index] == UInt8(ascii: "\\"),
                    bytes[index + 1] == UInt8(ascii: "u")
                {
                    let save = index
                    index += 2
                    let low = try hex4()
                    if (0xDC00..<0xE000).contains(low) {
                        code = 0x10000 + ((code - 0xD800) << 10) + (low - 0xDC00)
                    } else {
                        index = save
                    }
                }
                let scalar = Unicode.Scalar(code) ?? "\u{FFFD}"
                out.append(contentsOf: String(scalar).utf8)
            default: throw failure()
            }
        }
        throw failure()
    }
}
