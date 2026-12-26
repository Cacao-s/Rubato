import Foundation
import Combine

/// S13.
@MainActor
public final class BackupModel: ObservableObject {
    public static let fileExtension = "rubatobackup"

    @Published public private(set) var gameCount: Int?
    @Published public private(set) var lastExport: Int64?
    @Published public private(set) var busy = false
    @Published public private(set) var notice: Notice?
    /// Set when a picked backup passed its checks: ask before `restore()`.
    @Published public private(set) var candidate: RestoreCandidate?

    /// Nil without a cloud to write to.
    public let auto: AutoBackup?

    private let manager: BackupManager
    private let games: GameRepository
    private let device: DeviceStore
    private let nowMs: () -> Int64
    var onRestored: @MainActor (_ gameCount: Int) async -> Void = { _ in }

    init(
        manager: BackupManager, games: GameRepository, device: DeviceStore, auto: AutoBackup? = nil, nowMs: @escaping () -> Int64
    ) {
        self.auto = auto
        self.manager = manager
        self.games = games
        self.device = device
        self.nowMs = nowMs
        lastExport = device.lastExportAt
    }

    /// Call when S13 opens.
    public func load() async {
        notice = nil
        lastExport = device.lastExportAt
        gameCount = try? await offMain { [games] in try games.count() }
    }

    public func dismissNotice(_ shown: Notice) {
        if notice === shown { notice = nil }
    }

    /// `Rubato-backup-20261223.rubatobackup`
    public func defaultFileName() -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyyMMdd"
        let day = formatter.string(from: Date(timeIntervalSince1970: Double(nowMs()) / 1000))
        return "Rubato-backup-\(day).\(Self.fileExtension)"
    }

    /// Writes a backup to a temporary file for the system's save sheet. Report back with `exportFinished(_:)`.
    public func exportFile() async -> URL? {
        busy = true
        defer { busy = false }
        let name = defaultFileName()
        let now = nowMs()
        do {
            return try await offMain { [manager] in try manager.export(fileName: name, nowMs: now) }
        } catch {
            fail(error)
            return nil
        }
    }

    /// The save sheet closed: saved, or failed with an error. Nothing to report when it was cancelled.
    public func exportFinished(_ error: (any Error)? = nil) {
        if let error {
            fail(error)
            return
        }
        device.lastExportAt = nowMs()
        lastExport = device.lastExportAt
        notice = Notice(UiText(.s13_exported), problem: false)
    }

    private func fail(_ error: any Error) {
        notice = Notice(UiText(.s13_export_failed), problem: true, detail: error.localizedDescription)
    }

    /// Checks a picked backup and fills `candidate` when it is fine.
    public func pick(_ url: URL?) async {
        guard let url else { return }
        busy = true
        defer { busy = false }
        notice = nil
        do {
            candidate = try await offMain { [manager] in try manager.inspect(url) }
        } catch {
            let problem = (error as? BackupException)?.problem ?? .corrupt
            notice = Notice(UiText(problem.message), problem: true)
        }
    }

    public func cancelRestore() {
        guard !busy, let candidate else { return }
        manager.discard(candidate)
        self.candidate = nil
    }

    /// Replaces everything with `candidate`. On success the app is back on S1.
    public func restore() async {
        guard !busy, let candidate else { return }
        busy = true
        defer { busy = false }
        do {
            try await offMain { [manager] in try manager.restore(candidate) }
            self.candidate = nil
            auto?.dataReplaced()
            await onRestored(candidate.gameCount)
        } catch {
            manager.discard(candidate)
            self.candidate = nil
            notice = Notice(UiText(.s13_restore_failed), problem: true, detail: error.localizedDescription)
        }
    }
}

func offMain<T: Sendable>(_ work: @escaping @Sendable () throws -> T) async throws -> T {
    try await Task.detached(priority: .userInitiated) { try work() }.value
}
