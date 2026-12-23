public struct ChartMigrations: Sendable {
    public typealias Step = @Sendable (JSONObject) -> JSONObject

    public let currentVersion: Int
    private let steps: [Int: Step]

    public init(currentVersion: Int, steps: [Int: Step]) {
        for v in stride(from: 1, to: currentVersion, by: 1) {
            precondition(steps[v] != nil, "missing chart migration")
        }
        self.currentVersion = currentVersion
        self.steps = steps
    }

    public func upgrade(_ chart: JSONObject) throws -> JSONObject {
        guard case .number(let literal)? = chart["v"], let parsed = Int32(literal) else {
            throw ChartFormatException("chart v is missing or not an integer")
        }
        var version = Int(parsed)
        if version < 1 { throw ChartFormatException("chart v must be >= 1, was \(version)") }
        if version > currentVersion {
            throw ChartTooNewException(field: "v", found: version, supported: currentVersion)
        }
        var current = chart
        while version < currentVersion {
            let step = steps[version]!
            version += 1
            current = step(current)
            current["v"] = .int(version)
        }
        return current
    }

    public static let defaultMigrations = ChartMigrations(currentVersion: ChartJson.currentVersion, steps: [:])
}

func round3(_ value: Double) -> Double { Double((value * 1000.0).roundToLong()) / 1000.0 }

func round1(_ value: Double) -> Double { Double((value * 10.0).roundToLong()) / 10.0 }
