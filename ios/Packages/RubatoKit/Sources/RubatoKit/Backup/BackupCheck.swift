import RubatoCore
import RubatoEditing

/// The parts of a stored game or draft that the app calculates with.
public struct BackupLevel: Sendable {
    public var chartJson: String
    public var rangeStartMs: Int64
    public var rangeEndMs: Int64
    /// Nil for a draft.
    public var songDurationMs: Int64?

    public init(chartJson: String, rangeStartMs: Int64, rangeEndMs: Int64, songDurationMs: Int64?) {
        self.chartJson = chartJson
        self.rangeStartMs = rangeStartMs
        self.rangeEndMs = rangeEndMs
        self.songDurationMs = songDurationMs
    }
}

public protocol BackupSource {
    func hasSqliteHeader() -> Bool
    func integrityOk() throws -> Bool
    func tableNames() throws -> Set<String>
    func settingsRowCount() throws -> Int
    func userVersion() throws -> Int
    /// Brings the file up to the version of this app.
    func upgrade() throws
    func gameCount() throws -> Int
    func exportedAt() throws -> Int64?
    /// Every column holds the type and a number of the size the app reads back.
    func valuesOk() throws -> Bool
    func forEachLevel(_ body: (BackupLevel) throws -> Void) throws
}

public enum BackupVerdict: Equatable, Sendable {
    case ok(gameCount: Int, exportedAt: Int64?)
    case notBackup
    case corrupt
    case tooNew
}

public enum BackupCheck {
    /// The tables of the first version; later ones appear with `upgrade()`.
    public static let requiredTables: Set<String> = ["game", "best_record", "edit_draft", "settings", "backup_meta"]

    public static func check(_ source: some BackupSource, appUserVersion: Int) -> BackupVerdict {
        guard source.hasSqliteHeader() else { return .notBackup }
        do {
            guard try source.integrityOk() else { return .corrupt }
            guard try source.tableNames().isSuperset(of: requiredTables), try source.settingsRowCount() == 1 else {
                return .notBackup
            }
            let version = try source.userVersion()
            if version < 1 { return .notBackup }
            if version > appUserVersion { return .tooNew }
            try source.upgrade()
            guard try source.valuesOk() else { return .corrupt }
            try source.forEachLevel(verify)
            return .ok(gameCount: try source.gameCount(), exportedAt: try source.exportedAt())
        } catch {
            return .corrupt
        }
    }

    /// The limits of a shared level. A draft may be half done, so its notes are not judged.
    private static func verify(_ level: BackupLevel) throws {
        let chart = try ChartJson.decode(level.chartJson)
        let (start, end) = (level.rangeStartMs, level.rangeEndMs)
        guard RangeRules.validate(start, end) == nil, end <= ChartValidator.maxTimeMs else {
            throw ChartFormatException("range is not valid: \(start) to \(end)")
        }
        guard let duration = level.songDurationMs else { return }
        guard (1...ChartValidator.maxTimeMs).contains(duration) else {
            throw ChartFormatException("song duration is out of range: \(duration)")
        }
        let problems = ChartValidator.rangeProblems(chart, rangeStartMs: start, rangeEndMs: end)
        if !problems.isEmpty { throw ChartFormatException(problems.joined(separator: "; ")) }
    }
}
