import Combine
import Foundation

/// A backup in the player's cloud, written by this or another of their devices.
public struct CloudBackup: Identifiable, Equatable, Sendable {
    public let url: URL
    /// The kind of device, for example "iPhone".
    public let device: String
    public let changedAtMs: Int64
    public let isMine: Bool

    public var id: URL { url }

    public init(url: URL, device: String, changedAtMs: Int64, isMine: Bool) {
        self.url = url
        self.device = device
        self.changedAtMs = changedAtMs
        self.isMine = isMine
    }
}

/// S13: every installation keeps one file in the player's cloud and writes it again when the app is left after a change.
@MainActor
public final class AutoBackup: ObservableObject {
    public enum Status: Equatable, Sendable {
        case off
        case noCloud
        case never
        case saved(atMs: Int64, CloudFile.Upload)
        case failed
    }

    static let filePrefix = "Rubato"

    @Published public private(set) var isOn: Bool
    /// Nil until it is known.
    @Published public private(set) var status: Status?
    /// Newest first.
    @Published public private(set) var backups: [CloudBackup] = []

    private let cloud: any CloudFolder
    private let manager: BackupManager
    private let games: GameRepository
    private let device: DeviceStore
    private let fileName: String
    private let nowMs: () -> Int64
    private var running = false
    private var failed = false
    private var reachable: Bool?
    private var upload = CloudFile.Upload.done

    init(
        cloud: any CloudFolder, manager: BackupManager, games: GameRepository, device: DeviceStore, deviceName: String,
        nowMs: @escaping () -> Int64
    ) {
        self.cloud = cloud
        self.manager = manager
        self.games = games
        self.device = device
        self.nowMs = nowMs
        isOn = device.autoBackupOn
        fileName = "\(Self.filePrefix)-\(deviceName)-\(device.installation).\(BackupModel.fileExtension)"
    }

    /// Follows the folder while S13 is open.
    public func watch() async {
        await check()
        for await files in cloud.files() { show(files) }
    }

    public func setOn(_ on: Bool) {
        isOn = on
        device.autoBackupOn = on
        updateStatus()
        if on { Task { await run() } }
    }

    /// Writes the file of this installation if anything changed since the last time.
    func run() async {
        guard isOn, !running else { return }
        running = true
        defer { running = false }
        await check()
        let last = device.lastAutoBackup
        let now = nowMs()
        do {
            let written = try await offMain { [cloud, manager, games, fileName] () -> UInt32? in
                guard let folder = cloud.directory() else { return nil }
                let target = folder.appendingPathComponent(fileName)
                let counter = manager.db.changeCounter()
                if let last, last.counter == counter, FileManager.default.fileExists(atPath: target.path) { return nil }
                guard try games.hasPlayersOwn() else { return nil }
                let file = try manager.export(fileName: fileName, nowMs: now)
                defer { try? FileManager.default.removeItem(at: file) }
                try file.replaceCoordinated(target)
                return counter
            }
            failed = false
            if let written { device.lastAutoBackup = (now, written) }
        } catch {
            failed = true
        }
        updateStatus()
    }

    /// The data was replaced: whatever was backed up before says nothing about it.
    func dataReplaced() {
        if let last = device.lastAutoBackup { device.lastAutoBackup = (last.atMs, nil) }
    }

    private func check() async {
        reachable = (try? await offMain { [cloud] in cloud.directory() != nil }) ?? false
        updateStatus()
    }

    private func show(_ files: [CloudFile]) {
        upload = files.first { $0.url.lastPathComponent == fileName }?.upload ?? .done
        backups = files.compactMap { file in
            let parts = file.url.deletingPathExtension().lastPathComponent.split(separator: "-")
            guard parts.count == 3, parts[0] == Self.filePrefix else { return nil }
            return CloudBackup(
                url: file.url, device: String(parts[1]), changedAtMs: file.changedAtMs, isMine: file.url.lastPathComponent == fileName)
        }
        .sorted { $0.changedAtMs > $1.changedAtMs }
        updateStatus()
    }

    private func updateStatus() {
        if !isOn {
            status = .off
        } else if reachable == false {
            status = .noCloud
        } else if failed {
            status = .failed
        } else if let last = device.lastAutoBackup {
            status = .saved(atMs: last.atMs, upload)
        } else {
            status = .never
        }
    }
}

extension URL {
    /// Moves this file to `target`, in place of what is there.
    fileprivate func replaceCoordinated(_ target: URL) throws {
        var refused: NSError?
        var failure: (any Error)?
        NSFileCoordinator().coordinate(writingItemAt: target, options: .forReplacing, error: &refused) { target in
            do {
                if FileManager.default.fileExists(atPath: target.path) {
                    _ = try FileManager.default.replaceItemAt(target, withItemAt: self)
                } else {
                    try FileManager.default.moveItem(at: self, to: target)
                }
            } catch {
                failure = error
            }
        }
        if let error = refused ?? failure { throw error }
    }
}
