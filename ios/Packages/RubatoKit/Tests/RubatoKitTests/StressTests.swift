import Foundation
import RubatoCore
import RubatoEditing
import RubatoGenerator
import Testing

@testable import RubatoKit

private let library = ProcessInfo.processInfo.environment["STRESS_LIBRARY"]

/// The library of docs/scripts/stress-library.py. Skipped unless docs/scripts/stress-core.sh runs it.
@MainActor
@Suite(.serialized, .enabled(if: library != nil))
struct StressTests {
    private func perf<T>(_ name: String, times: Int = 5, _ work: () async throws -> T) async rethrows -> T {
        var took: [Duration] = []
        var result: T?
        let before = Self.memory(peak: false)
        for _ in 0..<times {
            result = nil
            let start = ContinuousClock.now
            result = try await work()
            took.append(ContinuousClock.now - start)
        }
        let ms = took.sorted()[times / 2] / .milliseconds(1)
        let grown = Self.memory(peak: false) - before
        print(#"PERF {"name":"\#(name)","ms":\#(String(format: "%.2f", ms)),"mb":\#(String(format: "%.0f", grown))}"#)
        return result!
    }

    private static func memory(peak: Bool) -> Double {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<natural_t>.size)
        _ = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
            }
        }
        return Double(peak ? UInt64(info.ledger_phys_footprint_peak) : info.phys_footprint) / 1_048_576
    }

    private struct Bench {
        let folder: TemporaryFolder
        let db: RubatoDb
        let games: GameRepository
        let files: SongFiles
        let list: [GameListItem]
        var dense: String { list.first { $0.label.title!.hasPrefix("A ") }!.id }
        var songs: URL { folder.url.appendingPathComponent("Songs") }
    }

    private func bench() throws -> Bench {
        let folder = try TemporaryFolder()
        let from = URL(fileURLWithPath: library!)
        let songs = folder.url.appendingPathComponent("Songs")
        try FileManager.default.createDirectory(at: songs, withIntermediateDirectories: true)
        for line in try String(contentsOf: from.appendingPathComponent("songs.tsv"), encoding: .utf8).split(separator: "\n") {
            let parts = line.split(separator: "\t").map(String.init)
            try FileManager.default.copyItem(
                at: from.appendingPathComponent(parts[1]), to: songs.appendingPathComponent(parts[0]))
        }
        let file = folder.url.appendingPathComponent("rubato.db")
        try FileManager.default.copyItem(at: from.appendingPathComponent("rubato.db"), to: file)
        let db = try RubatoDb(url: file)
        let games = GameRepository(db)
        return Bench(
            folder: folder, db: db, games: games,
            files: SongFiles(root: folder.url, resources: Repo.assets, library: EmptySongLibrary()), list: try games.list())
    }

    @Test func libraryAndBackup() async throws {
        let bench = try bench()
        #expect(bench.list.count >= 1000)
        _ = try await perf("list") { try bench.games.list() }
        _ = await perf("which songs are there") { bench.list.filter { bench.files.isReadable($0.song?.uri) } }
        _ = await perf("sort by title") { bench.list.sorted(by: .title) }
        _ = try await perf("clean up at the start") { bench.files.removeUnused(keep: try bench.games.songUris()) }
        let manager = BackupManager(db: bench.db, files: bench.files, appVersion: "1", directory: bench.folder.url)
        let backup = try await perf("backup", times: 3) { try manager.export(fileName: "b.db", nowMs: 1) }
        let candidate = try await perf("backup, check", times: 1) { try manager.inspect(backup) }
        try await perf("backup, restore", times: 1) { try manager.restore(candidate) }
        let transfer = LevelTransfer(games: bench.games, appVersion: "1", directory: bench.folder.url)
        let dense = bench.dense
        let level = try await perf("share, write") { try #require(try transfer.build(dense, nowMs: 1)) }
        let shared = try transfer.writeShared(level)
        _ = try await perf("share, read") { try transfer.read(shared) }
    }

    @Test func editor() async throws {
        let bench = try bench()
        let charts = DbChartStore(bench.db, bench.games)
        let drafts = DbEditDraftStore(bench.db)
        let dense = bench.dense
        let stored = try await perf("editor, load the level") { try #require(try charts.load(dense)) }
        let editor = await perf("editor, open") {
            EditorController(
                game: stored,
                services: EditorServices(
                    files: bench.files, decoder: FakeDecoder(), audio: FakeAudio(), generator: FakeGenerator(),
                    background: CountingBackground(), charts: charts, drafts: drafts),
                draft: nil, hasBestRecord: true, compensationMs: { _ in 0 }, now: { 0 }, onTrial: { _, _ in },
                onLeave: {})
        }
        editor.viewHeight = 400
        var step = 0
        await perf("editor, a frame", times: 101) {
            editor.tick()
            _ = editor.page
        }
        await perf("editor, add a note", times: 101) {
            step += 1
            editor.seekTo(Int64(step) * 2_900)
            editor.touchDown(0.5, 0.31)
            editor.touchUp()
        }
        await perf("editor, draw a line", times: 21) {
            step += 1
            editor.seekTo(Int64(step) * 2_300)
            editor.touchDown(0.2, 0.3)
            for move in 1...60 { editor.touchMove(0.2 + Double(move) * 0.008, 0.3 + Double(move) * 0.008) }
            editor.touchUp()
        }
        await perf("editor, undo", times: 51) { editor.undo() }
        editor.openDensity()
        await perf("editor, move the density slider", times: 41) {
            step += 1
            editor.densityChanged(0.5 + Double(step % 30) * 0.05)
        }
        editor.closePanel()
        await perf("editor, keep a draft") { editor.onHostStopped() }
        await perf("editor, save", times: 1) { _ = editor.save() }
        #expect(!editor.isDirty)
        await perf("editor, 2,000 edits", times: 1) {
            for index in 0..<2000 {
                editor.seekTo(Int64(index % 100) * 2_900)
                editor.mode = index % 2 == 0 ? .add : .remove
                editor.touchDown(0.5, 0.31)
                editor.touchUp()
            }
        }
    }

    @Test func songs() async throws {
        let bench = try bench()
        let from = URL(fileURLWithPath: library!)
        let decoder = LiveSongDecoder()
        let covered = from.appendingPathComponent("cover.mp3")
        #expect(await perf("cover, 3000 px") { await decoder.cover(covered, maxEdge: 320) } != nil)
        _ = await perf("cover, none") { await decoder.cover(from.appendingPathComponent("plain.mp3"), maxEdge: 320) }
        let long = from.appendingPathComponent("long.mp3")
        let info = try await perf("two hours, read the length", times: 1) { try await decoder.info(long) }
        #expect(info.durationMs > 7_000_000)
        let uri = try await perf("two hours, copy into the app", times: 1) { try bench.files.importFile(long) }
        _ = try await perf("ten minutes, waveform", times: 1) {
            let pcm = try await decoder.decode(long, startUs: 0, endUs: 600_000_000) { _ in }
            return Waveform.peaks(pcm, fromMs: 0, toMs: 600_000, buckets: 1000)
        }
        let song = try await SongInfoLoader(files: bench.files, decoder: decoder).load(uri, sourceKind: SongKind.document)
        let pipeline = GenerationPipeline(files: bench.files, decoder: decoder)
        for start: Int64 in [0, 6_800_000] {
            _ = try await perf("five minutes from \(start / 60_000) min, make a level", times: 1) {
                try await pipeline.run(song, startMs: start, endMs: start + 300_000) { _, _ in }
            }
        }
        print(#"PERF {"name":"highest memory","mb":\#(Int(Self.memory(peak: true)))}"#)
    }
}
