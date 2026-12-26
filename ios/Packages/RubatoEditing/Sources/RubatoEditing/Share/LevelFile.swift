import Foundation
import RubatoCore
import RubatoGenerator

public struct LevelSong: Equatable, Sendable {
    public var title: String?
    public var artist: String?
    public var fileName: String?
    public var durationMs: Int64
    /// What the song sounds like, to line the level up with another copy of it.
    public var print: SongPrint?

    public init(title: String?, artist: String?, fileName: String?, durationMs: Int64, print: SongPrint? = nil) {
        self.title = title
        self.artist = artist
        self.fileName = fileName
        self.durationMs = durationMs
        self.print = print
    }
}

public struct LevelFile: Equatable, Sendable {
    public var appVersion: String
    public var exportedAt: Int64
    public var song: LevelSong
    public var rangeStartMs: Int64
    public var rangeEndMs: Int64
    public var chart: Chart

    public init(
        appVersion: String, exportedAt: Int64, song: LevelSong, rangeStartMs: Int64, rangeEndMs: Int64, chart: Chart
    ) {
        self.appVersion = appVersion
        self.exportedAt = exportedAt
        self.song = song
        self.rangeStartMs = rangeStartMs
        self.rangeEndMs = rangeEndMs
        self.chart = chart
    }
}

public enum LevelFileProblem: CaseIterable, Sendable {
    case notLevel
    case tooNew
}

public struct LevelFileException: Error {
    public let problem: LevelFileProblem
    public let message: String
    public let cause: (any Error)?

    public init(_ problem: LevelFileProblem, _ message: String, cause: (any Error)? = nil) {
        self.problem = problem
        self.message = message
        self.cause = cause
    }
}

public enum LevelFileCodec {
    public static let kind = "rubato.level"
    public static let format = 1
    public static let fileExtension = "rubato"
    public static let maxBytes = 4 * 1024 * 1024
    public static let maxTextLength = 500

    private static let maxFileNameLength = 80

    public static func encode(_ file: LevelFile) throws -> String {
        let chart = try JSONValue.parse(ChartJson.encode(file.chart))
        var song: [(String, JSONValue)] = [
            ("title", .nullable(file.song.title)),
            ("artist", .nullable(file.song.artist)),
            ("fileName", .nullable(file.song.title == nil ? file.song.fileName : nil)),
            ("durationMs", .long(file.song.durationMs)),
        ]
        if let print = file.song.print { song.append(("print", .string(print.text))) }
        let root = JSONObject([
            ("kind", .string(kind)),
            ("format", .int(format)),
            ("appVersion", .string(file.appVersion)),
            ("exportedAt", .long(file.exportedAt)),
            ("song", .object(JSONObject(song))),
            (
                "range",
                .object(JSONObject([("startMs", .long(file.rangeStartMs)), ("endMs", .long(file.rangeEndMs))]))
            ),
            ("chart", chart),
        ])
        return JSONValue.object(root).encoded()
    }

    public static func decode(_ data: Data) throws -> LevelFile {
        if data.count > maxBytes { throw notLevel("file is larger than \(maxBytes) bytes") }
        guard var text = String(data: data, encoding: .utf8) else { throw notLevel("not UTF-8") }
        if text.unicodeScalars.first == "\u{FEFF}" { text.unicodeScalars.removeFirst() }
        return try decode(text)
    }

    public static func decode(_ text: String) throws -> LevelFile {
        let parsed: JSONValue
        do {
            parsed = try JSONValue.parse(text)
        } catch {
            throw notLevel("not JSON", cause: error)
        }
        guard let root = parsed.objectValue else { throw notLevel("root is not an object") }
        if string(root, "kind") != kind { throw notLevel("kind is not \(kind)") }
        guard let version = number(root, "format").flatMap({ Int32($0) }) else {
            throw notLevel("format is missing")
        }
        if version < 1 { throw notLevel("format must be >= 1") }
        if version > format {
            throw LevelFileException(.tooNew, "format \(version) is newer than \(format)")
        }

        guard let songObject = root["song"]?.objectValue else { throw notLevel("song is missing") }
        guard let duration = long(songObject, "durationMs") else { throw notLevel("song.durationMs is missing") }
        if duration <= 0 { throw notLevel("song.durationMs must be > 0") }
        if duration > ChartValidator.maxTimeMs { throw notLevel("song.durationMs is out of range") }
        let song = LevelSong(
            title: try nullableText(songObject, "title"),
            artist: try nullableText(songObject, "artist"),
            fileName: try nullableText(songObject, "fileName"),
            durationMs: duration,
            print: string(songObject, "print").flatMap(SongPrint.init(text:)))
        guard let rangeObject = root["range"]?.objectValue else { throw notLevel("range is missing") }
        guard let start = long(rangeObject, "startMs") else { throw notLevel("range.startMs is missing") }
        guard let end = long(rangeObject, "endMs") else { throw notLevel("range.endMs is missing") }
        if let problem = RangeRules.validate(start, end) { throw notLevel("range is not valid: \(problem)") }

        guard let chartElement = root["chart"], chartElement.objectValue != nil else {
            throw notLevel("chart is missing")
        }
        let chart: Chart
        do {
            chart = try ChartJson.decode(chartElement.encoded())
            _ = try ChartJson.decode(ChartJson.encode(chart))
        } catch let error as ChartTooNewException {
            throw LevelFileException(.tooNew, error.message, cause: error)
        } catch let error as ChartFormatException {
            throw notLevel(error.message, cause: error)
        }
        let problems = ChartValidator.rangeProblems(chart, rangeStartMs: start, rangeEndMs: end)
        if !problems.isEmpty { throw notLevel(problems.joined(separator: "; ")) }

        return LevelFile(
            appVersion: try nullableText(root, "appVersion") ?? "",
            exportedAt: long(root, "exportedAt") ?? 0,
            song: song,
            rangeStartMs: start,
            rangeEndMs: end,
            chart: chart)
    }

    public static func defaultFileName(_ label: String) -> String {
        var cleaned = ""
        var length = 0
        for scalar in label.trimmingCharacters(in: .whitespacesAndNewlines).unicodeScalars {
            let illegal = scalar.value < 0x20 || scalar.value == 0x7F || "\\/:*?\"<>|".unicodeScalars.contains(scalar)
            let kept: Unicode.Scalar = illegal ? "_" : scalar
            length += kept.utf16.count
            if length > maxFileNameLength { break }
            cleaned.unicodeScalars.append(kept)
        }
        return "\(cleaned.isEmpty ? "rubato" : cleaned).\(fileExtension)"
    }

    private static func notLevel(_ message: String, cause: (any Error)? = nil) -> LevelFileException {
        LevelFileException(.notLevel, message, cause: cause)
    }

    private static func string(_ object: JSONObject, _ key: String) -> String? {
        if case .string(let value)? = object[key] { return value }
        return nil
    }

    private static func number(_ object: JSONObject, _ key: String) -> String? {
        if case .number(let value)? = object[key] { return value }
        return nil
    }

    private static func long(_ object: JSONObject, _ key: String) -> Int64? {
        number(object, key).flatMap { Int64($0) }
    }

    private static func nullableText(_ object: JSONObject, _ key: String) throws -> String? {
        guard let value = object[key], value != .null else { return nil }
        guard case .string(let text) = value else { throw notLevel("\(key) must be a string or null") }
        if text.utf16.count > maxTextLength { throw notLevel("\(key) is longer than \(maxTextLength)") }
        return text
    }
}
