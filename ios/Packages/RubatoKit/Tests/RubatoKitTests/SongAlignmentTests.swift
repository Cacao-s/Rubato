import Foundation
import RubatoCore
import RubatoEditing
import RubatoGenerator
import Testing

@testable import RubatoKit

@MainActor
@Suite(.timeLimit(.minutes(2)))
struct SongAlignmentTests {
    private let firstNote = DemoChart.build().notes[0].t

    private func rows(_ app: Harness) throws -> [GameRow] { try app.model.list.compactMap { try app.model.games.row($0.id) } }

    private func sound(_ app: Harness, _ title: String, seed: UInt64, laterMs: Int64 = 0) {
        app.decoder.sounds.withLock { $0[title] = FakeDecoder.Sound(seed: seed, laterMs: laterMs) }
    }

    private func oneGame(_ app: Harness) async throws -> GameListItem {
        sound(app, "Song", seed: 1)
        return try await app.createGame("Song")
    }

    @Test func anotherCopyOfTheSongMovesTheLevelWithoutAsking() async throws {
        let app = try await Harness()
        let game = try await oneGame(app)
        sound(app, "Song (other rip)", seed: 1, laterMs: 640)
        app.model.openReassignPicker(game.id)
        try await app.pick("Song (other rip)", 204_000)
        #expect(app.model.mismatchPrompt == nil, "name and length differ, but it is the same recording")
        #expect(app.model.message?.text == UiText(.s1_msg_reassigned_aligned))
        let row = try #require(try app.model.games.row(game.id))
        let chart = try ChartJson.decode(row.chartJson)
        #expect(abs(chart.notes[0].t - firstNote - 640) <= 5)
        #expect(row.rangeStartMs == chart.notes[0].t - firstNote && row.chartRev == 1)
        let print = try #require(row.songPrint.flatMap(SongPrint.init(text:)))
        #expect(print.startMs == chart.notes[0].t - firstNote, "the print moved along")
    }

    @Test func gamesOfTheSameFileMoveTogetherWithTheirDrafts() async throws {
        let app = try await Harness()
        sound(app, "Song", seed: 1)
        let first = try await app.createGame("Song")
        let ref = try #require(first.song)
        let second = try app.model.games.create(
            ref, rangeStartMs: 0, rangeEndMs: DemoChart.rangeEndMs, chart: DemoChart.build(), nowMs: 2)
        await app.model.loadList()
        app.model.openEditor(second)
        try await waitUntil("editor") { app.model.editor?.songState == .ready }
        let editor = app.model.editor!
        editor.touchDown(0.5, editor.page.yAtTime(400))
        editor.touchUp()
        editor.onHostStopped()

        sound(app, "Copy", seed: 1, laterMs: -1_200)
        editor.requestReassign()
        try await app.pick("Copy", 198_800)
        try await waitUntil("back in the editor") { app.model.screen == .edit }
        #expect(app.model.message?.text == UiText(.s1_msg_reassigned_others_aligned, .int(1)))
        let starts = try rows(app).map { try ChartJson.decode($0.chartJson).notes[0].t }
        #expect(starts.count == 2 && starts.allSatisfy { abs($0 - (firstNote - 1_200)) <= 5 })
        #expect(abs(editor.state.chart.notes.map(\.t).max()! - DemoChart.build().notes.map(\.t).max()! + 1_200) <= 5)
        #expect(editor.isDirty)
        editor.undo()
        #expect(abs(editor.state.playable[0].t - (firstNote - 1_200)) <= 5, "undo stays lined up")
    }

    @Test func aRecordingThatSoundsDifferentIsAskedAboutEvenWithTheSameName() async throws {
        let app = try await Harness()
        let game = try await oneGame(app)
        app.model.openPrepare(game.id)
        try await waitUntil("play") { app.model.screen == .play }
        app.model.exitPlay()
        #expect(try app.model.games.songPrint(game.id) != nil, "made while preparing")
        sound(app, "Song", seed: 2)
        app.model.openReassignPicker(game.id)
        try await app.pick("Song")
        let prompt = try #require(app.model.mismatchPrompt)
        #expect(prompt.mismatch == SongMismatch(titleDiffers: false, durationDiffers: false, soundDiffers: true))
        app.model.confirmMismatch()
        try await waitUntil("used anyway") { app.model.screen == .games }
        #expect(try ChartJson.decode(try app.model.games.row(game.id)!.chartJson).notes[0].t == firstNote)
        #expect(app.model.message?.text == UiText(.s1_msg_reassigned))
    }

    @Test func aLevelOfAFriendIsLinedUpWithMyCopy() async throws {
        let app = try await Harness()
        let game = try await oneGame(app)
        let url = try #require(await app.model.shareURL(game.id))
        let shared = try LevelFileCodec.decode(try Data(contentsOf: url))
        #expect(shared.song.print != nil)

        sound(app, "Mine", seed: 1, laterMs: 230)
        app.model.onLevelFilePicked(url)
        try await waitUntil("listened") { app.model.importDraft?.verdict != nil }
        #expect(app.model.importDraft?.verdict == .fits(offsetMs: 0), "the game it came from is on this phone")
        app.model.openImportSongPicker()
        try await app.pick("Mine", 200_230)
        let draft = try #require(app.model.importDraft)
        #expect(app.model.mismatchPrompt == nil && app.model.screen == .importLevel)
        #expect(abs(try #require(draft.verdict).offsetMs - 230) <= 5)
        app.model.confirmImport(withSong: true)
        try await waitUntil("imported") { draft.createdId != nil }
        let row = try #require(try app.model.games.row(draft.createdId!))
        let moved = draft.verdict!.offsetMs
        #expect(row.rangeStartMs == moved && row.rangeEndMs == DemoChart.rangeEndMs + moved)
        #expect(try ChartJson.decode(row.chartJson).notes[0].t == firstNote + moved)
        #expect(row.songPrint.flatMap(SongPrint.init(text:))?.startMs == shared.song.print!.startMs + moved)
    }

    @Test func importingWithoutASongKeepsTheLevelAsItWasMade() async throws {
        let app = try await Harness()
        let game = try await oneGame(app)
        let url = try #require(await app.model.shareURL(game.id))
        app.model.deleteGame(game.id)
        try await waitUntil("deleted") { app.model.list.isEmpty }
        app.model.onLevelFilePicked(url)
        try await waitUntil("import") { app.model.importDraft != nil }
        app.model.confirmImport(withSong: false)
        try await waitUntil("imported") { app.model.importDraft?.createdId != nil }
        let id = app.model.importDraft!.createdId!
        #expect(try app.model.games.songPrint(id) != nil)
        app.model.closeImport()

        sound(app, "Later", seed: 1, laterMs: 3_000)
        app.model.openReassignPicker(id)
        try await app.pick("Later", 203_000)
        #expect(app.model.mismatchPrompt == nil)
        #expect(abs(try ChartJson.decode(try app.model.games.row(id)!.chartJson).notes[0].t - firstNote - 3_000) <= 5)
    }
}

@Suite struct SongVerdictTests {
    private let other = SongMismatch(titleDiffers: true, durationDiffers: false)

    private func heard(_ likeness: Double, _ offset: Int64 = 400) -> SongPrint.Match { .init(likeness: likeness, offsetMs: offset) }

    @Test func whatIsHeardWinsOverTheNames() {
        #expect(SongVerdict.of(metadata: other, heard: heard(0.9)) == .fits(offsetMs: 400))
        #expect(
            SongVerdict.of(metadata: nil, heard: heard(0.3))
                == .differs(SongMismatch(titleDiffers: false, durationDiffers: false, soundDiffers: true)))
    }

    @Test func whenItIsHardToTellTheNamesDecide() {
        #expect(SongVerdict.of(metadata: other, heard: heard(0.75)) == .differs(other))
        #expect(SongVerdict.of(metadata: nil, heard: heard(0.75)) == .fits(offsetMs: 400))
        #expect(SongVerdict.of(metadata: nil, heard: heard(0.6)) == .fits(offsetMs: 0))
    }

    @Test func withoutAPrintOnlyTheNamesAreCompared() {
        #expect(SongVerdict.of(metadata: nil, heard: nil) == .fits(offsetMs: 0))
        #expect(SongVerdict.of(metadata: other, heard: nil) == .differs(other))
    }

    @Test func aFewMillisecondsAreNotWorthMoving() {
        #expect(SongVerdict.of(metadata: nil, heard: heard(0.95, -9)) == .fits(offsetMs: 0))
        #expect(SongVerdict.of(metadata: nil, heard: heard(0.95, -11)) == .fits(offsetMs: -11))
    }
}
