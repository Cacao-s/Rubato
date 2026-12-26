import Foundation
import GRDB
import RubatoCore
import Testing

@testable import RubatoKit

@MainActor
struct AutoBackupTests {
    private let folder: TemporaryFolder
    private let cloud: URL
    private let db: RubatoDb
    private let games: GameRepository
    private let manager: BackupManager
    private let device = DeviceStore(newDefaults())
    private let clock = Locked(Int64(1_000))

    init() throws {
        folder = try TemporaryFolder()
        cloud = folder.url.appendingPathComponent("cloud")
        db = try RubatoDb(url: folder.url.appendingPathComponent("rubato.db"))
        games = GameRepository(db)
        manager = BackupManager(
            db: db, files: SongFiles(root: folder.url, resources: Repo.assets, library: EmptySongLibrary()), appVersion: "1.0.0",
            directory: folder.url.appendingPathComponent("tmp"))
    }

    private func auto(_ url: URL?, device other: DeviceStore? = nil) -> AutoBackup {
        AutoBackup(
            cloud: PlainCloudFolder(url), manager: manager, games: games, device: other ?? device, deviceName: "iPhone",
            nowMs: { [clock] in clock.withLock { $0 } })
    }

    @discardableResult
    private func addGame(uri: String = "file://a") throws -> String {
        try games.create(
            SongRef(uri: uri, source: SongKind.document, title: "Song", artist: nil, fileName: "a.mp3", durationMs: 200_000),
            rangeStartMs: DemoChart.rangeStartMs, rangeEndMs: DemoChart.rangeEndMs, chart: DemoChart.build(), nowMs: 1)
    }

    private var files: [URL] { (try? FileManager.default.contentsOfDirectory(at: cloud, includingPropertiesForKeys: nil)) ?? [] }

    private func count(_ file: URL) throws -> Int {
        let candidate = try manager.inspect(file)
        defer { manager.discard(candidate) }
        return candidate.gameCount
    }

    @Test func leavingAfterAChangeWritesTheSameFileAgain() async throws {
        let auto = auto(cloud)
        try addGame()
        await auto.run()
        #expect(auto.status == .saved(atMs: 1_000, .done))
        #expect(files.count == 1)
        #expect(try count(files[0]) == 1)

        clock.withLock { $0 = 2_000 }
        await auto.run()
        #expect(auto.status == .saved(atMs: 1_000, .done), "nothing changed")

        try addGame()
        await auto.run()
        #expect(auto.status == .saved(atMs: 2_000, .done))
        #expect(files.count == 1)
        #expect(try count(files[0]) == 2)
        #expect(try FileManager.default.contentsOfDirectory(atPath: folder.url.path + "/tmp/backup").isEmpty)
    }

    /// A phone that was just set up must not hide the backup its owner is looking for.
    @Test func theDemoAloneIsNotBackedUp() async throws {
        let auto = auto(cloud)
        let demo = try addGame(uri: DemoSongRef.uri)
        await auto.run()
        #expect(files.isEmpty)
        #expect(auto.status == .never)
        try db.write { try $0.execute(sql: "UPDATE game SET chart_rev = 2 WHERE id = ?", arguments: [demo]) }
        await auto.run()
        #expect(files.count == 1)
    }

    /// After installing again the old file is still there to restore from.
    @Test func everyInstallationHasAFileOfItsOwn() async throws {
        try addGame()
        await auto(cloud).run()
        let second = DeviceStore(newDefaults())
        let reinstalled = auto(cloud, device: second)
        await reinstalled.run()
        #expect(files.count == 2)
        let watching = Task { await reinstalled.watch() }
        try await waitUntil("listed") { reinstalled.backups.count == 2 }
        watching.cancel()
        #expect(reinstalled.backups.filter(\.isMine).count == 1)
        #expect(reinstalled.backups.allSatisfy { $0.device == "iPhone" })
    }

    @Test func preferencesThatMovedToAnotherDeviceStartAFileOfTheirOwn() {
        let defaults = newDefaults()
        let old = DeviceStore(defaults, model: "iPhone16,1")
        let installation = old.installation
        old.lastAutoBackup = (5, 6)
        #expect(DeviceStore(defaults, model: "iPhone16,1").installation == installation)
        let moved = DeviceStore(defaults, model: "iPhone18,1")
        #expect(moved.installation != installation)
        #expect(moved.lastAutoBackup == nil)
    }

    @Test func switchedOffOrWithoutACloudNothingIsWritten() async throws {
        try addGame()
        let nowhere = auto(nil)
        await nowhere.run()
        #expect(nowhere.status == .noCloud)
        let off = auto(cloud)
        off.setOn(false)
        await off.run()
        #expect(off.status == .off)
        #expect(files.isEmpty)
        #expect(!auto(cloud).isOn)
        off.setOn(true)
        try await waitUntil("written") { files.count == 1 }
    }

    @Test func aFolderThatRefusesIsReportedAndTriedAgain() async throws {
        try addGame()
        try FileManager.default.createDirectory(at: cloud, withIntermediateDirectories: true)
        try FileManager.default.setAttributes([.posixPermissions: 0o500], ofItemAtPath: cloud.path)
        let auto = auto(cloud)
        await auto.run()
        #expect(auto.status == .failed)
        try FileManager.default.setAttributes([.posixPermissions: 0o700], ofItemAtPath: cloud.path)
        await auto.run()
        #expect(auto.status == .saved(atMs: 1_000, .done))
    }

    /// Without a write in between, the counter of a restored file can equal the one of the last backup.
    @Test func restoredDataIsBackedUpAgain() async throws {
        let auto = auto(cloud)
        let model = BackupModel(manager: manager, games: games, device: device, auto: auto, nowMs: { 1 })
        try addGame()
        await auto.run()
        let old = folder.url.appendingPathComponent("old.rubatobackup")
        try FileManager.default.copyItem(at: files[0], to: old)
        try addGame()
        await auto.run()
        await model.pick(old)
        await model.restore()
        await auto.run()
        #expect(try count(files[0]) == 1)
    }
}
