import Foundation
import RubatoCore

@testable import RubatoKit

@MainActor
final class Harness {
    let folder: TemporaryFolder
    let audio = FakeAudio()
    let vibration = FakeVibration()
    let decoder = FakeDecoder()
    let generator = FakeGenerator()
    let library = FakeLibrary()
    let background = CountingBackground()
    let localizer = Localizer(preferredLanguages: { ["en-US"] })
    let defaults = newDefaults()
    private(set) var model: AppModel!

    init(demo: Bool = false, tutorialSeen: Bool = true) async throws {
        folder = try TemporaryFolder()
        LibraryPrefs(defaults).demoSeeded = !demo
        let device = DeviceStore(defaults)
        device.tutorialSeen = tutorialSeen
        device.saveCalibration(audio.currentOutput!, offsetMs: 30, by: CalibrationEntry.byTap)
        try await launch()
    }

    /// Starts the app again on the same data.
    func launch() async throws {
        model = try AppModel(
            AppEnvironment(
                directory: folder.url.appendingPathComponent("app"),
                temporaryDirectory: folder.url.appendingPathComponent("tmp"), defaults: defaults,
                resources: Repo.assets, localizer: localizer, library: library, decoder: decoder, audio: audio,
                vibration: vibration, generator: generator, background: background, appVersion: "1.0.0", guaranteedFingers: 5,
                maxRefreshRate: 120))
        try await waitUntil("list") { self.model.listLoaded }
    }

    var copies: [String] {
        let path = folder.url.appendingPathComponent("app/Songs").path
        return ((try? FileManager.default.contentsOfDirectory(atPath: path)) ?? []).map { "songs/\($0)" }
    }

    func songFile(_ title: String, _ durationMs: Int64 = 200_000, ext: String = "mp3") throws -> URL {
        try folder.file("\(title).\(ext)", "\(title)|Artist|\(durationMs)")
    }

    func pick(_ title: String, _ durationMs: Int64 = 200_000) async throws {
        model.onSongFilePicked(try songFile(title, durationMs))
        try await waitUntil("song read") { !self.model.loadingSong }
    }

    /// Goes through S2 to S4 and back to S1.
    @discardableResult
    func createGame(_ title: String, _ durationMs: Int64 = 200_000) async throws -> GameListItem {
        model.openSongPicker(.newGame)
        try await pick(title, durationMs)
        model.rangeLengthMs = DemoChart.rangeEndMs
        model.startGenerate()
        try await waitUntil("generated") { self.model.createdGameId != nil }
        let id = model.createdGameId!
        try await waitUntil("listed") { self.model.list.contains { $0.id == id } }
        model.go(.games)
        return model.list.first { $0.id == id }!
    }

    func finishGame() async throws {
        let play = model.play!
        play.start()
        audio.games.last!.songUs = Int64(play.game.endMs * 1000) + 60_000_000
        play.renderFrame(presentNanos: 0)
        try await waitUntil("finished") { self.model.play == nil }
    }

    func message() -> String? { model.message.map { localizer.text($0.text) } }
}
