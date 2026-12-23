public class ChartFormatException: Error, CustomStringConvertible, @unchecked Sendable {
    public let message: String
    public let cause: (any Error)?

    public init(_ message: String, cause: (any Error)? = nil) {
        self.message = message
        self.cause = cause
    }

    public var description: String { message }
}

public final class ChartTooNewException: ChartFormatException, @unchecked Sendable {
    public let field: String
    public let found: Int
    public let supported: Int

    public init(field: String, found: Int, supported: Int) {
        self.field = field
        self.found = found
        self.supported = supported
        super.init("chart \(field) \(found) is newer than supported \(supported)")
    }
}

public enum ChartJson {
    public static let currentVersion = 1

    public static func decode(_ text: String) throws -> Chart { try decode(text, migrations: .defaultMigrations) }

    static func decode(_ text: String, migrations: ChartMigrations) throws -> Chart {
        let root: JSONValue
        do {
            root = try JSONValue.parse(text)
        } catch {
            throw ChartFormatException("chart is not valid JSON", cause: error)
        }
        guard let object = root.objectValue else { throw ChartFormatException("chart must be a JSON object") }
        let upgraded = try migrations.upgrade(object)
        let chart = try toChart(upgraded)
        try ChartValidator.requireValid(chart)
        return chart
    }

    public static func encode(_ chart: Chart) -> String { toJson(chart).encoded() }

    private struct RawNote {
        var t: Int64
        var k: String
        var x: Double
        var d: Int64?
        var p: [LinePoint]?
        var s: String
        var i: Double?
        var on: Bool
    }

    private static func toChart(_ root: JSONObject) throws -> Chart {
        let v = Fields(root, "chart")
        _ = try v.int("v")
        let geo = try v.int("geo")
        let timing = try v.object("timing")
        let decodedTiming = Timing(
            bpm: try timing.double("bpm"), variable: try timing.bool("variable"),
            beats: try timing.array("beats").map { try timing.asLong($0, "beats") },
            bars: try timing.array("bars").map { try timing.asInt($0, "bars") })
        let sweep = try v.object("sweep")
        let periodMs = try sweep.long("periodMs")
        let originMs = try sweep.long("originMs")
        let yTop = try sweep.double("yTop")
        let yBot = try sweep.double("yBot")
        let firstDir = try sweep.string("firstDir")
        let density = try v.object("density")
        let decodedDensity = Density(value: try density.double("value"), base: try density.int("base"))
        let analyzed = try v.array("analyzed").map { element -> AnalyzedSpan in
            let span = try v.asObject(element, "analyzed")
            return AnalyzedSpan(
                startMs: try span.long("startMs"), endMs: try span.long("endMs"), gen: try span.string("gen"),
                cfg: try span.int("cfg"))
        }
        let raw = try v.array("notes").map { element -> RawNote in
            let note = try v.asObject(element, "notes")
            return RawNote(
                t: try note.long("t"), k: try note.string("k"), x: try note.double("x"),
                d: try note.optional("d") { try note.asLong($0, "d") },
                p: try note.optional("p") { value in
                    guard let items = value.arrayValue else { throw note.invalid("p") }
                    return try items.map(linePoint)
                },
                s: try note.string("s"),
                i: try note.optional("i") { try note.asDouble($0, "i") },
                on: try note.bool("on"))
        }
        guard let direction = SweepDirection(rawValue: firstDir) else {
            throw ChartFormatException("unknown sweep.firstDir '\(firstDir)'")
        }
        let notes = try raw.enumerated().map { try toNote($1, $0) }
        return Chart(
            geometryVersion: geo, timing: decodedTiming,
            sweep: Sweep(periodMs: periodMs, originMs: originMs, yTop: yTop, yBot: yBot, firstDir: direction),
            density: decodedDensity, analyzed: analyzed, notes: sortedNotes(notes))
    }

    private static func linePoint(_ value: JSONValue) throws -> LinePoint {
        guard let array = value.arrayValue, array.count == 2 else {
            throw ChartFormatException("chart fields are invalid: line point must be [time, x]")
        }
        guard case .number(let time) = array[0], let t = Int64(time) else {
            throw ChartFormatException("chart fields are invalid: line point time must be an integer")
        }
        guard case .number(let number) = array[1], let x = Double(number) else {
            throw ChartFormatException("chart fields are invalid: line point x must be a number")
        }
        return LinePoint(t: t, x: x)
    }

    private static func toNote(_ raw: RawNote, _ index: Int) throws -> Note {
        guard let source = NoteSource(rawValue: raw.s) else {
            throw ChartFormatException("notes[\(index)]: unknown source '\(raw.s)'")
        }
        switch NoteKind(rawValue: raw.k) {
        case .tap:
            return .tap(TapNote(t: raw.t, x: raw.x, source: source, importance: raw.i, enabled: raw.on))
        case .hold:
            guard let d = raw.d else { throw ChartFormatException("notes[\(index)]: hold needs d") }
            return .hold(HoldNote(t: raw.t, x: raw.x, durationMs: d, source: source, importance: raw.i, enabled: raw.on))
        case .line:
            guard let p = raw.p else { throw ChartFormatException("notes[\(index)]: line needs p") }
            return .line(LineNote(t: raw.t, x: raw.x, points: p, source: source, importance: raw.i, enabled: raw.on))
        case nil:
            throw ChartFormatException("notes[\(index)]: unknown kind '\(raw.k)'")
        }
    }

    private static func sortedNotes(_ notes: [Note]) -> [Note] {
        notes.enumerated().sorted {
            if $0.element.t != $1.element.t { return $0.element.t < $1.element.t }
            if $0.element.x != $1.element.x { return $0.element.x < $1.element.x }
            return $0.offset < $1.offset
        }.map(\.element)
    }

    private static func toJson(_ chart: Chart) -> JSONValue {
        let timing = chart.timing
        let sweep = chart.sweep
        return .object(
            JSONObject([
                ("v", .int(currentVersion)),
                ("geo", .int(chart.geometryVersion)),
                (
                    "timing",
                    .object(
                        JSONObject([
                            ("bpm", .double(round1(timing.bpm))),
                            ("variable", .bool(timing.variable)),
                            ("beats", .array(timing.beats.map(JSONValue.long))),
                            ("bars", .array(timing.bars.map(JSONValue.int))),
                        ]))
                ),
                (
                    "sweep",
                    .object(
                        JSONObject([
                            ("periodMs", .long(sweep.periodMs)),
                            ("originMs", .long(sweep.originMs)),
                            ("yTop", .double(round3(sweep.yTop))),
                            ("yBot", .double(round3(sweep.yBot))),
                            ("firstDir", .string(sweep.firstDir.rawValue)),
                        ]))
                ),
                (
                    "density",
                    .object(
                        JSONObject([
                            ("value", .double(round1(chart.density.value))),
                            ("base", .int(chart.density.base)),
                        ]))
                ),
                (
                    "analyzed",
                    .array(
                        chart.analyzed.map { span in
                            .object(
                                JSONObject([
                                    ("startMs", .long(span.startMs)),
                                    ("endMs", .long(span.endMs)),
                                    ("gen", .string(span.gen)),
                                    ("cfg", .int(span.cfg)),
                                ]))
                        })
                ),
                ("notes", .array(sortedNotes(chart.notes).map(noteJson))),
            ]))
    }

    private static func noteJson(_ note: Note) -> JSONValue {
        var out = JSONObject([
            ("t", .long(note.t)),
            ("k", .string(note.kind.rawValue)),
            ("x", .double(round3(note.x))),
        ])
        if case .hold(let hold) = note { out["d"] = .long(hold.durationMs) }
        if case .line(let line) = note {
            out["p"] = .array(line.points.map { .array([.long($0.t), .double(round3($0.x))]) })
        }
        out["s"] = .string(note.source.rawValue)
        if let importance = note.importance { out["i"] = .double(round3(importance)) }
        out["on"] = .bool(note.enabled)
        return .object(out)
    }
}

private struct Fields {
    let object: JSONObject
    let path: String

    init(_ object: JSONObject, _ path: String) {
        self.object = object
        self.path = path
    }

    func invalid(_ key: String) -> ChartFormatException {
        ChartFormatException("chart fields are invalid: \(path).\(key)")
    }

    private func required(_ key: String) throws -> JSONValue {
        guard let value = object[key], value != .null else { throw invalid(key) }
        return value
    }

    func optional<T>(_ key: String, _ read: (JSONValue) throws -> T) throws -> T? {
        guard let value = object[key], value != .null else { return nil }
        return try read(value)
    }

    private func literal(_ value: JSONValue, _ key: String) throws -> String {
        switch value {
        case .number(let n): return n
        case .string(let s): return s
        default: throw invalid(key)
        }
    }

    func asLong(_ value: JSONValue, _ key: String) throws -> Int64 {
        guard let out = Int64(try literal(value, key)) else { throw invalid(key) }
        return out
    }

    func asInt(_ value: JSONValue, _ key: String) throws -> Int {
        guard let out = Int32(try literal(value, key)) else { throw invalid(key) }
        return Int(out)
    }

    func asDouble(_ value: JSONValue, _ key: String) throws -> Double {
        guard let out = Double(try literal(value, key)), out.isFinite else { throw invalid(key) }
        return out
    }

    func asObject(_ value: JSONValue, _ key: String) throws -> Fields {
        guard let out = value.objectValue else { throw invalid(key) }
        return Fields(out, key)
    }

    func long(_ key: String) throws -> Int64 { try asLong(required(key), key) }
    func int(_ key: String) throws -> Int { try asInt(required(key), key) }
    func double(_ key: String) throws -> Double { try asDouble(required(key), key) }
    func object(_ key: String) throws -> Fields { try asObject(required(key), key) }

    func string(_ key: String) throws -> String {
        guard case .string(let s) = try required(key) else { throw invalid(key) }
        return s
    }

    func bool(_ key: String) throws -> Bool {
        switch try required(key) {
        case .bool(let b): return b
        case .string("true"): return true
        case .string("false"): return false
        default: throw invalid(key)
        }
    }

    func array(_ key: String) throws -> [JSONValue] {
        guard let items = try required(key).arrayValue else { throw invalid(key) }
        return items
    }
}
