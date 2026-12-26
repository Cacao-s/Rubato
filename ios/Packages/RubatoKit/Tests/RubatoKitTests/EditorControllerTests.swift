import Foundation
import RubatoCore
import RubatoEditing
import RubatoGenerator
import Testing

@testable import RubatoKit

@MainActor
@Suite(.timeLimit(.minutes(2)))
struct EditorControllerTests {
    @MainActor final class Bench {
        let folder: TemporaryFolder
        let audio = FakeAudio()
        let decoder = FakeDecoder()
        let generator = FakeGenerator()
        let background = CountingBackground()
        let games: GameRepository
        let drafts: DbEditDraftStore
        let charts: DbChartStore
        let id: String
        var nanos: Int64 = 0
        var trials: [(PlayableSong, Int64)] = []
        var left = 0
        var reassigned = 0

        init(title: String = "Song", durationMs: Int64 = 200_000, withSong: Bool = true) throws {
            folder = try TemporaryFolder()
            let db = try RubatoDb(url: nil)
            games = GameRepository(db)
            drafts = DbEditDraftStore(db)
            charts = DbChartStore(db, games)
            _ = try folder.file("song.mp3", "\(title)|Artist|\(durationMs)")
            try FileManager.default.createDirectory(
                at: folder.url.appendingPathComponent("Songs"), withIntermediateDirectories: true)
            try FileManager.default.moveItem(
                at: folder.url.appendingPathComponent("song.mp3"),
                to: folder.url.appendingPathComponent("Songs/song.mp3"))
            id = try games.create(
                withSong
                    ? SongRef(
                        uri: "songs/song.mp3", source: SongKind.document, title: "Song", artist: "Artist",
                        fileName: "song.mp3", durationMs: 200_000) : nil,
                rangeStartMs: DemoChart.rangeStartMs, rangeEndMs: DemoChart.rangeEndMs, chart: DemoChart.build(),
                nowMs: 1)
        }

        func open(best: Bool = false) throws -> EditorController {
            let editor = EditorController(
                game: try #require(try charts.load(id)),
                services: EditorServices(
                    files: SongFiles(root: folder.url, resources: Repo.assets, library: EmptySongLibrary()),
                    decoder: decoder, audio: audio, generator: generator, background: background, charts: charts,
                    drafts: drafts),
                draft: try drafts.load(id), hasBestRecord: best, compensationMs: { $0 ? 100 : 0 },
                now: { [unowned self] in nanos }, onTrial: { [unowned self] in trials.append(($0, $1)) },
                onLeave: { [unowned self] in left += 1 }, onReassign: { [unowned self] in reassigned += 1 })
            editor.viewHeight = 400
            return editor
        }

        func ready() async throws -> EditorController {
            let editor = try open()
            try await waitUntil("song") { editor.songState == .ready }
            return editor
        }
    }

    private func y(_ editor: EditorController, _ ms: Int64) -> Double { editor.page.yAtTime(ms) }

    private func tap(_ editor: EditorController, _ x: Double, at ms: Int64) {
        editor.touchDown(x, y(editor, ms))
        editor.touchUp()
    }

    @Test func tapAddsAndTheRemoveModeTakesItAway() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        let before = editor.state.playable.count
        tap(editor, 0.5, at: 500)
        #expect(editor.state.playable.count == before + 1)
        #expect(editor.isDirty && editor.canUndo)
        editor.mode = .remove
        tap(editor, 0.5, at: 500)
        #expect(editor.state.playable.count == before)
        editor.undo()
        #expect(editor.state.playable.count == before + 1)
        editor.undo()
        #expect(!editor.isDirty && editor.canRedo)
    }

    @Test func longPressAndDragMakesAHold() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        let before = editor.state.counts.hold
        editor.touchDown(0.5, y(editor, 500))
        bench.nanos += EditorController.longPressMs * 1_000_000
        editor.tick()
        #expect(editor.gesturePreview != nil)
        editor.touchMove(0.5, y(editor, 1_500))
        editor.touchUp()
        #expect(editor.state.counts.hold == before + 1)
        #expect(editor.gesturePreview == nil)
    }

    @Test func draggingRightAwayDrawsALine() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        let before = editor.state.counts.line
        editor.touchDown(0.3, y(editor, 300))
        for step in 1...6 { editor.touchMove(0.3 + 0.05 * Double(step), y(editor, 300 + Int64(step) * 200)) }
        editor.touchUp()
        #expect(editor.state.counts.line == before + 1)
    }

    @Test func aNoteOnTopOfAnotherIsRefusedWithAReason() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        editor.seekTo(2_000)
        let before = editor.state.playable.count
        tap(editor, 0.3, at: 2_000)
        #expect(editor.state.playable.count == before)
        #expect(editor.reject?.blockers.isEmpty == false)
        #expect(editor.notice != nil)
        bench.nanos += 5_000_000_000
        editor.tick()
        #expect(editor.reject == nil && editor.notice == nil)
    }

    @Test func playingFollowsTheSongAndStopsAtTheEndOfTheRange() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        editor.changeSpeed(0.5)
        editor.play()
        let player = try #require(bench.audio.players.last)
        #expect(player.hasPcm && player.speed == 0.5)
        player.songUs = 5_000_000
        editor.tick()
        #expect(editor.timeMs == 5_000)
        player.songUs = 40_000_000
        editor.tick()
        #expect(!editor.playing && !player.playing)
        #expect(editor.timeMs == DemoChart.rangeEndMs - 1)
    }

    @Test func notesTappedWhilePlayingLandWhereTheyWereHeard() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        editor.play()
        let player = try #require(bench.audio.players.last)
        player.songUs = 700_000
        player.anchorNanos = bench.nanos
        editor.tick()
        let before = Set(editor.state.playable.map(\.t))
        editor.touchDown(0.5, 0.5)
        editor.touchUp()
        let added = Set(editor.state.playable.map(\.t)).subtracting(before)
        #expect(added == [500], "700 ms minus 100 ms latency snaps to 500; without it, to 750")
    }

    @Test func playingDuringACallStopsAndSaysWhy() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        let player = try #require(bench.audio.players.last)
        bench.audio.musicAllowed = false
        editor.play()
        #expect(!editor.playing && !player.playing)
        #expect(editor.notice == UiText(.s5_call_notice))

        bench.audio.musicAllowed = true
        editor.play()
        #expect(editor.playing && player.playing)
        bench.audio.musicAllowed = false
        editor.seekTo(5_000)
        #expect(!editor.playing && !player.playing)
        #expect(editor.timeMs == 5_000)
    }

    @Test func densityIsPreviewedThenKeptAsOneStep() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        editor.openDensity()
        #expect(editor.densityBeforeAuto == editor.state.autoCount)
        editor.densityChanged(0.5)
        #expect(editor.state.autoCount < editor.densityBeforeAuto)
        #expect(!editor.isDirty)
        editor.densityReleased()
        #expect(editor.isDirty)
        editor.closePanel()
        editor.undo()
        #expect(editor.state.autoCount == editor.densityBeforeAuto)
    }

    @Test func aWiderRangeIsAnalyzedAndTheWorkGoesOnInTheBackground() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        editor.openRange()
        try await waitUntil("waveform") { editor.whole.waveform != nil && editor.whole.progress == nil }
        editor.draftEndMs = 60_000
        editor.applyRange()
        #expect(bench.background.open.count == 1)
        #expect(editor.extendProgress != nil)
        try await waitUntil("extended") { editor.panel == .none }
        #expect(bench.generator.extended.withLock { $0 }.map(\.endMs) == [60_000])
        #expect(editor.state.rangeEndMs == 60_000)
        #expect(editor.isDirty)
        try await waitUntil("background time returned") { bench.background.open.isEmpty }
    }

    @Test func aFailedAnalysisKeepsTheOldRange() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        bench.generator.plan.withLock { $0.failure = NoRhythmException("x") }
        editor.openRange()
        editor.draftEndMs = 60_000
        editor.applyRange()
        try await waitUntil("message") { editor.rangeMessage != nil }
        #expect(editor.rangeMessage == UiText(.s31_fail_no_rhythm))
        #expect(editor.panel == .range && editor.extendProgress == nil)
        #expect(editor.state.rangeEndMs == DemoChart.rangeEndMs)
    }

    @Test func aShorterRangeNeedsNoSong() throws {
        let bench = try Bench(withSong: false)
        let editor = try bench.open()
        #expect(editor.songState == .missing && !editor.hasMusic)
        editor.openRange()
        editor.draftEndMs = 20_000
        editor.applyRange()
        #expect(editor.state.rangeEndMs == 20_000)
        editor.openRange()
        editor.draftEndMs = 90_000
        editor.applyRange()
        #expect(editor.panel == .range)
    }

    @Test func leavingWithEditsAsksFirst() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        tap(editor, 0.5, at: 500)
        editor.requestExit()
        #expect(editor.showExitDialog && bench.left == 0)
        editor.discardAndLeave()
        #expect(bench.left == 1)
        #expect(bench.audio.players.last(where: \.hasPcm)?.released == true)
        #expect(try bench.games.list()[0].chartRev == 1)
    }

    /// SwiftUI keeps the last controller after the screen is gone; five minutes of music are 53 MB.
    @Test func aClosedEditorHoldsNoMusic() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        #expect(editor.pcm != nil)
        editor.requestExit()
        #expect(bench.left == 1)
        #expect(editor.pcm == nil)
        #expect(bench.audio.players.last?.hasPcm == false)
    }

    @Test func savingSaysTheBestRecordWillBeMarked() throws {
        let bench = try Bench(withSong: false)
        let editor = try bench.open(best: true)
        tap(editor, 0.5, at: 500)
        #expect(editor.save())
        #expect(editor.notice == UiText(.s8_notice_saved_best, .text(UiText(.common_chart_changed))))
        #expect(!editor.isDirty)
    }

    @Test func aDraftIsOfferedOnlyForTheSameVersionOfTheLevel() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        tap(editor, 0.5, at: 500)
        editor.onHostStopped()
        #expect(try bench.open().pendingDraft != nil)
        try bench.drafts.save(
            EditDraft(
                gameId: bench.id, baseChartRev: 9, rangeStartMs: 0, rangeEndMs: 34_000, chart: DemoChart.build(),
                savedAtMs: 1))
        #expect(try bench.open().pendingDraft == nil)
    }

    @Test func aDraftWhoseSongChangedAsksAboutTheSongFirst() async throws {
        let bench = try Bench(title: "Something else", durationMs: 90_000)
        try bench.drafts.save(
            EditDraft(
                gameId: bench.id, baseChartRev: 1, rangeStartMs: 0, rangeEndMs: 34_000, chart: DemoChart.build(),
                savedAtMs: 1))
        let editor = try bench.open()
        try await waitUntil("checked") { !editor.checkingSong }
        #expect(editor.songMismatch?.mismatch == SongMismatch(titleDiffers: true, durationDiffers: true))
        #expect(!editor.showDraftDialog)
        editor.keepMismatchedSong()
        #expect(editor.showDraftDialog)
        editor.discardDraft()
        #expect(try bench.drafts.load(bench.id) == nil)
    }

    @Test func nothingIsPublishedForEveryFrame() async throws {
        let bench = try Bench()
        let editor = try await bench.ready()
        try await waitUntil("waveform") { editor.waveform != nil }
        editor.play()
        var published = 0
        let watch = editor.objectWillChange.sink { published += 1 }
        for frame in 1...60 {
            bench.audio.players.last?.songUs = Int64(frame) * 16_667
            editor.tick()
        }
        #expect(published == 0)
        #expect(editor.timeMs == 1_000)
        editor.pause()
        #expect(published == 1)
        watch.cancel()
    }
}
