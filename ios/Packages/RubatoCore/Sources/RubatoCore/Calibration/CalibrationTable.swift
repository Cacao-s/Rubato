public struct CalibrationEntry: Equatable, Sendable {
    public static let byTap = "tap"
    public static let byManual = "manual"

    public var type: String
    public var name: String
    public var offsetMs: Int
    public var by: String
    public var at: Int64

    public init(type: String, name: String, offsetMs: Int, by: String, at: Int64) {
        self.type = type
        self.name = name
        self.offsetMs = offsetMs
        self.by = by
        self.at = at
    }
}

public struct CalibrationTable: Sendable {
    public let entries: [CalibrationEntry]

    public init(_ entries: [CalibrationEntry] = []) {
        var seen = Set<[String]>()
        self.entries = entries.filter { seen.insert([$0.type, $0.name]).inserted }
    }

    public func entryFor(_ device: OutputDevice) -> CalibrationEntry? {
        entries.first { $0.type == device.kind.code && $0.name == device.name }
    }

    public func isCalibrated(_ device: OutputDevice) -> Bool { entryFor(device) != nil }

    public func offsetFor(_ device: OutputDevice) -> Int {
        entryFor(device)?.offsetMs ?? DefaultLatency.forKind(device.kind)
    }

    public func put(_ device: OutputDevice, offsetMs: Int, by: String, atMillis: Int64) -> CalibrationTable {
        let entry = CalibrationEntry(
            type: device.kind.code, name: device.name, offsetMs: clampOffset(offsetMs), by: by, at: atMillis)
        return CalibrationTable(entries.filter { !($0.type == entry.type && $0.name == entry.name) } + [entry])
    }

    public func toJson() -> String {
        JSONValue.array(
            entries.map { entry in
                .object(
                    JSONObject([
                        ("type", .string(entry.type)),
                        ("name", .string(entry.name)),
                        ("offsetMs", .int(entry.offsetMs)),
                        ("by", .string(entry.by)),
                        ("at", .long(entry.at)),
                    ]))
            }
        ).encoded()
    }

    public static func fromJson(_ text: String?) -> CalibrationTable {
        guard let text, let items = (try? JSONValue.parse(text))?.arrayValue else { return CalibrationTable() }
        var entries: [CalibrationEntry] = []
        for item in items {
            guard let object = item.objectValue,
                case .string(let type)? = object["type"],
                case .string(let name)? = object["name"],
                case .number(let offsetText)? = object["offsetMs"], let offset = Int32(offsetText),
                case .string(let by)? = object["by"],
                case .number(let atText)? = object["at"], let at = Int64(atText)
            else { return CalibrationTable() }
            entries.append(CalibrationEntry(type: type, name: name, offsetMs: Int(offset), by: by, at: at))
        }
        return CalibrationTable(
            entries.filter {
                (CalibrationParams.offsetMinMs...CalibrationParams.offsetMaxMs).contains($0.offsetMs)
                    && OutputKind(rawValue: $0.type) != nil
            })
    }
}
