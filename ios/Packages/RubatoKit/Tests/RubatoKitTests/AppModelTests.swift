import Foundation
import RubatoCore
import RubatoEditing
import RubatoGenerator
import Testing

@testable import RubatoKit

@MainActor
@Suite(.timeLimit(.minutes(2)))
struct AppModelTests {
    // MARK: List

    @Test func demoSongIsThereOnTheFirstLaunchOnly() async throws {
        let app = try await Harness(demo: true)
        #expect(app.model.list.map(\.isDemo) == [true])
        #expect(app.model.missingIds.isEmpty)
        #expect(app.model.selectedId == app.model.list[0].id)
        app.model.deleteGame(app.model.list[0].id)
        try await waitUntil("deleted") { app.model.list.isEmpty }
        try await app.launch()
        #expect(app.model.list.isEmpty)
    }

    @Test func aDeletedDemoSongCanBeRestoredOnce() async throws {
        let app = try await Harness(demo: true)
        #expect(!app.model.canRestoreDemo)
        app.model.restoreDemoSong()
        app.model.deleteGame(app.model.list[0].id)
        try await waitUntil("deleted") { app.model.list.isEmpty }
        try await app.createGame("Mine")
        #expect(app.model.canRestoreDemo)
        app.model.restoreDemoSong()
        app.model.restoreDemoSong()
        try await waitUntil("restored") { app.model.message?.text == UiText(.s9_demo_restored) }
        #expect(app.model.list.count { $0.isDemo } == 1)
        #expect(app.model.list.count == 2)
        #expect(app.model.selectedId == app.model.list.first { $0.isDemo }?.id)
        #expect(app.model.missingIds.isEmpty)
        #expect(!app.model.canRestoreDemo)
    }

    @Test func sortIsRememberedAndSelectsTheFirst() async throws {
        let app = try await Harness()
        try await app.createGame("B")
        try await app.createGame("A")
        app.model.chooseSort(.title)
        #expect(app.model.list.map(\.title) == ["A", "B"])
        #expect(app.model.selectedId == app.model.list[0].id)
        try await app.launch()
        #expect(app.model.sort == .title)
    }

    @Test func gameWithoutItsSongIsMarked() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        try FileManager.default.removeItem(at: app.folder.url.appendingPathComponent("app/S\(game.song!.uri.dropFirst())"))
        app.model.onHostResumed()
        try await waitUntil("missing") { app.model.missingIds == [game.id] }
    }

    // MARK: Creating

    @Test func listeningDuringACallSaysWhyAndPlaysNothing() async throws {
        let app = try await Harness()
        app.model.openSongPicker(.newGame)
        try await app.pick("Song")
        let preview = try #require(app.model.songPreview)
        app.audio.musicAllowed = false
        preview.toggle(.start, startMs: 0, endMs: 90_000)
        try await waitUntil("refused") { preview.previewing == nil }
        #expect(preview.notice == UiText(.s5_call_notice))
        #expect(app.audio.players.last?.released == true)

        app.audio.musicAllowed = true
        preview.toggle(.start, startMs: 0, endMs: 90_000)
        #expect(preview.previewing == .start)
        #expect(preview.notice == nil)
        try await waitUntil("heard") { app.audio.players.last?.playing == true }
    }

    /// A long song used to have neither: reading all of it into memory takes 10 MB a minute.
    @Test func aSongOfAnHourHasAWaveformAndCanBeListenedTo() async throws {
        let app = try await Harness()
        app.model.openSongPicker(.newGame)
        app.decoder.failures.withLock { $0.hold = true }
        try await app.pick("Mix", 3_600_000)
        let preview = try #require(app.model.songPreview)
        try await waitUntil("half of the waveform") { preview.waveform != nil }
        #expect(preview.progress == 0.5 && preview.waveform?.last == 0 && preview.canPreview)
        app.decoder.failures.withLock { $0.hold = false }
        try await waitUntil("all of it") { preview.progress == nil }
        #expect(preview.waveform?.last == 0.5 && !preview.unreadable)

        preview.toggle(.end, startMs: 3_000_000, endMs: 3_090_000)
        #expect(preview.previewing == .end)
        try await waitUntil("heard") { app.audio.players.last?.playing == true }
        #expect(app.audio.players.last?.songUs == 3_085_000_000)
        #expect(app.decoder.excerpts.withLock { $0 } == [3_085_000_000...3_090_000_000], "only the piece that is heard")
        #expect(app.decoder.decoded.withLock { $0 }.count == 1)

        app.audio.players.last?.songUs = 3_090_000_000
        try await waitUntil("stopped at the end of the range") { preview.previewing == nil }
        preview.toggle(.end, startMs: 3_000_000, endMs: 3_090_000)
        try await waitUntil("heard again") { app.audio.players.last?.playing == true }
        #expect(app.decoder.excerpts.withLock { $0 }.count == 1, "the same piece is not read twice")
    }

    @Test func aSongThatCannotBeListenedToSaysSo() async throws {
        let app = try await Harness()
        app.model.openSongPicker(.newGame)
        try await app.pick("Song")
        let preview = try #require(app.model.songPreview)
        try await waitUntil("waveform") { preview.progress == nil }
        app.decoder.failures.withLock { $0.decode = AudioDecodeException("damaged") }
        preview.toggle(.start, startMs: 0, endMs: 90_000)
        try await waitUntil("explained") { preview.notice != nil }
        #expect(preview.previewing == nil && preview.notice == UiText(.s1_msg_unreadable))
        app.model.openSongPicker(.newGame)
        try await app.pick("Other")
        try await waitUntil("no waveform") { app.model.songPreview?.unreadable == true }
        #expect(app.model.songPreview?.waveform == nil && app.model.songPreview?.progress == nil)
    }

    @Test func createsAGameFromAPickedFile() async throws {
        let app = try await Harness()
        app.model.openSongPicker(.newGame)
        #expect(app.model.screen == .songPick)
        try await app.pick("Song")
        #expect(app.model.screen == .range)
        #expect(app.model.songPick == nil)
        #expect(app.model.song?.title == "Song")
        #expect(app.model.rangeLengthMs == 90_000)
        try await waitUntil("waveform") { app.model.songPreview?.progress == nil }
        app.model.startGenerate()
        #expect(app.model.screen == .generate)
        #expect(app.model.songPreview == nil)
        #expect(app.background.open.count == 1)
        try await waitUntil("created") { app.model.createdGameId != nil }
        guard case .done(let generated) = app.model.generation else {
            Issue.record("not done")
            return
        }
        #expect(generated.song.rangeEndMs == 90_000)
        try await waitUntil("listed") { app.model.list.count == 1 && app.background.open.isEmpty }
        app.model.go(.games)
        #expect(app.model.list[0].song?.title == "Song")
        #expect(app.model.list[0].song?.fileName == "Song.mp3")
        #expect(app.copies == [app.model.list[0].song!.uri])
    }

    @Test func leavingWithoutCreatingDeletesTheCopy() async throws {
        let app = try await Harness()
        app.model.openSongPicker(.newGame)
        try await app.pick("Song")
        #expect(app.copies.count == 1)
        app.model.go(.games)
        try await waitUntil("copy deleted") { app.copies.isEmpty }
        #expect(app.model.song == nil)
    }

    @Test func songsThatCannotBeUsedAreExplained() async throws {
        let app = try await Harness()
        app.model.openSongPicker(.newGame)
        try await app.pick("Short", 9_999)
        #expect(app.model.message?.text == UiText(.s1_msg_too_short))
        #expect(app.model.screen == .songPick)
        #expect(app.copies.isEmpty)

        app.model.onSongFilePicked(try app.folder.file("broken.mp3", "noise"))
        try await waitUntil("read") { !app.model.loadingSong }
        #expect(app.model.message?.text == UiText(.s1_msg_unreadable))
        #expect(app.copies.isEmpty)

        app.model.onSongFilePicked(try app.songFile("Video", ext: "mov"))
        try await waitUntil("read") { !app.model.loadingSong }
        #expect(app.model.message?.text == UiText(.s1_msg_unsupported))

        app.model.onSongFilePicked(try app.songFile("Bought long ago", ext: "m4p"))
        try await waitUntil("read") { !app.model.loadingSong }
        #expect(app.model.message?.text == UiText(.s1_msg_protected))
        #expect(app.copies.isEmpty)
    }

    @Test func librarySongsUseTheNamesOfTheLibrary() async throws {
        let app = try await Harness()
        let file = try app.songFile("Tag in the file")
        app.library.state.withLock {
            $0.files[42] = file
            $0.songs = [
                DeviceSong(uri: "ipod-library:42", title: "Edited", artist: "Me", durationMs: 200_000, fileName: nil)
            ]
        }
        app.model.openSongPicker(.newGame)
        let picker = try #require(app.model.songPick)
        #expect(picker.access == .notDetermined)
        await picker.load()
        #expect(picker.songs == nil)
        await picker.requestAccess()
        #expect(picker.access == .authorized)
        #expect(picker.rows.count == 1)
        app.model.onSongPicked(picker.rows[0].song)
        try await waitUntil("range") { app.model.screen == .range }
        #expect(app.model.song?.title == "Edited")
        #expect(app.model.song?.sourceKind == SongKind.mediaStore)
        #expect(app.copies.isEmpty)
    }

    @Test func eachFailureSaysWhatHelps() async throws {
        let app = try await Harness()
        app.model.openSongPicker(.newGame)
        try await app.pick("Song")
        let cases: [(any Error, UiText, Bool)] = [
            (SongUnavailableException("x"), UiText(.s4_fail_unavailable), false),
            (AudioDecodeException("x"), UiText(.s4_fail_decode), false),
            (NoRhythmException("x"), UiText(.s4_fail_no_rhythm), true),
            (TimedOut(what: "x"), UiText(.s4_fail_other, "TimedOut"), true),
        ]
        for (error, message, retryRange) in cases {
            app.generator.plan.withLock { $0.failure = error }
            app.model.startGenerate()
            try await waitUntil("failed") {
                if case .failed = app.model.generation { true } else { false }
            }
            guard case .failed(let shown, let retry) = app.model.generation else { return }
            #expect(shown == message)
            #expect(retry == retryRange)
        }
        try await waitUntil("background time returned") { app.background.open.isEmpty }
        app.model.go(.range)
        #expect(app.model.song != nil)
        #expect(app.model.songPreview != nil)
    }

    @Test func cancellingKeepsTheRangeAndCreatesNothing() async throws {
        let app = try await Harness()
        app.model.openSongPicker(.newGame)
        try await app.pick("Song")
        app.model.rangeStartMs = 20_000
        app.model.rangeLengthMs = 60_000
        app.generator.plan.withLock { $0.hold = true }
        app.model.startGenerate()
        try await waitUntil("progress") {
            if case .running(.melody, _) = app.model.generation { true } else { false }
        }
        app.model.cancelGenerate()
        #expect(app.model.screen == .range)
        #expect(app.model.rangeStartMs == 20_000 && app.model.rangeLengthMs == 60_000)
        try await waitUntil("stopped") { app.background.open.isEmpty }
        #expect(try app.model.games.count() == 0)
    }

    /// On a slow device a cancelled run reports once more after the next one began.
    @Test func aCancelledRunDoesNotMoveTheBarOfTheNextOne() async throws {
        let app = try await Harness()
        app.model.openSongPicker(.newGame)
        try await app.pick("Song")
        app.generator.plan.withLock { $0.hold = true }
        app.model.startGenerate()
        try await waitUntil("first run") { app.generator.reports.withLock { $0.count } == 1 }
        app.model.cancelGenerate()
        app.model.startGenerate()
        try await waitUntil("second run") { app.generator.reports.withLock { $0.count } == 2 }
        let reports = app.generator.reports.withLock { $0 }
        reports[0](.notes, 0.9)
        reports[1](.melody, 0.75)
        try await waitUntil("own progress") {
            if case .running(.melody, 0.75) = app.model.generation { true } else { false }
        }
        app.model.cancelGenerate()
    }

    // MARK: Preparing and playing

    @Test func firstGameShowsHowToPlayThenStarts() async throws {
        let app = try await Harness(tutorialSeen: false)
        let game = try await app.createGame("Song")
        app.model.openPrepare(game.id)
        #expect(app.model.screen == .prepare)
        try await waitUntil("how to") { app.model.screen == .howTo }
        app.model.tutorialDone()
        #expect(app.model.screen == .play)
        #expect(app.model.play?.isTrial == false)
        #expect(app.decoder.decoded.withLock { $0.last } == 0...35_500_000)
        app.model.exitPlay()
        #expect(app.model.screen == .games)
        #expect(app.model.play == nil && app.audio.games[0].released)
        app.model.openPrepare(game.id)
        try await waitUntil("straight to play") { app.model.screen == .play }
        try await waitUntil("played at") { app.model.list[0].lastPlayedAt != nil }
    }

    @Test func missingMusicIsAskedThenPlayedInSilence() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        app.decoder.failures.withLock { $0.decode = SongUnavailableException("gone") }
        app.model.openPrepare(game.id)
        try await waitUntil("asked") { app.model.prepare?.alerts == [.missingMusic] }
        #expect(app.model.prepare?.offsetMs == DefaultLatency.touchOnlyMs)
        app.model.acceptMissingMusic()
        #expect(app.model.screen == .play)
        #expect(!app.audio.games[0].hasMusic)
        #expect(app.model.play?.game.compensationMs == Double(DefaultLatency.touchOnlyMs))
        app.model.play?.start()
        app.audio.games[0].interrupt(AudioInterruption(.outputChanged, output: OutputDevice(kind: .bluetooth, name: "Buds")))
        #expect(app.model.play?.uncalibrated == nil)
        #expect(app.model.play?.game.compensationMs == Double(DefaultLatency.touchOnlyMs))
    }

    @Test func newBluetoothOutputIsCalibratedFirst() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        let buds = OutputDevice(kind: .bluetooth, name: "Buds")
        app.audio.currentOutput = buds
        app.model.openPrepare(game.id)
        try await waitUntil("asked") { app.model.prepare?.alerts == [.uncalibrated(device: buds)] }
        app.model.go(.calibrate)
        app.model.settingsState.saveCalibration(buds, offsetMs: 210, by: CalibrationEntry.byTap)
        app.model.backToPrepare()
        #expect(app.model.screen == .play)
        #expect(app.model.play?.game.compensationMs == 210)
    }

    @Test func calibrationOpenedFromThePauseReturnsToTheSameGame() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        app.model.openPrepare(game.id)
        try await waitUntil("play") { app.model.screen == .play }
        let play = try #require(app.model.play)
        play.start()
        let buds = OutputDevice(kind: .bluetooth, name: "Buds")
        app.audio.currentOutput = buds
        app.audio.games[0].interrupt(AudioInterruption(.outputChanged, output: buds))
        #expect(play.uncalibrated == buds)
        app.model.go(.calibrate)
        app.model.settingsState.saveCalibration(buds, offsetMs: 210, by: CalibrationEntry.byTap)
        app.model.leaveCalibration()
        #expect(app.model.screen == .play)
        #expect(app.model.play === play)
        #expect(play.uncalibrated == nil)
        play.resume()
        #expect(play.phase == .playing)
        #expect(play.game.compensationMs == 210)
    }

    @Test func tooManyFingersIsWarnedOncePerLevelVersion() async throws {
        let app = try await Harness()
        var chart = DemoChart.build()
        chart.notes += (0..<6).map { .tap(TapNote(t: 33_000, x: 0.1 + 0.15 * Double($0), importance: 0.5)) }
        app.generator.plan.withLock { [chart] in $0.chart = chart }
        let game = try await app.createGame("Song")
        #expect(game.maxSimul == 6)
        app.model.settingsState.saveTouchMax(4)
        app.model.openPrepare(game.id)
        try await waitUntil("asked") { app.model.prepare?.alerts.isEmpty == false }
        #expect(app.model.prepare?.alerts == [.touchLimit(simultaneous: 6, fingers: 4, guaranteed: 5)])
        app.model.acceptTouchLimit()
        #expect(app.model.screen == .play)
        app.model.exitPlay()
        app.model.openPrepare(game.id)
        try await waitUntil("not asked again") { app.model.screen == .play }
    }

    @Test func duringACallTheGameWaits() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        app.audio.inCall = true
        app.model.openPrepare(game.id)
        try await waitUntil("call") { app.model.prepare?.callNotice == true }
        #expect(app.model.screen == .prepare)
        app.audio.inCall = false
        app.model.retryPrepare()
        #expect(app.model.screen == .play)
    }

    @Test func unreadableLevelReturnsToTheList() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        var row = try #require(try app.model.games.row(game.id))
        row.id = "broken"
        row.chartJson = "{"
        try app.model.games.insert(row)
        try await waitUntil("listed") { app.model.list.count == 2 }
        app.model.openPrepare("broken")
        try await waitUntil("message") { app.model.message != nil }
        #expect(app.model.message?.text == UiText(.s1_msg_game_unreadable))
        #expect(app.model.screen == .games)
        app.model.dismissMessage(app.model.message!)
        #expect(app.model.message == nil)
        app.model.openEditor("broken")
        try await waitUntil("message") { app.model.message != nil }
        #expect(app.model.editor == nil)
    }

    @Test func finishedGameStoresTheBestRecord() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        app.model.openPrepare(game.id)
        try await waitUntil("play") { app.model.screen == .play }
        try await app.finishGame()
        #expect(app.model.screen == .result)
        #expect(app.model.result?.best?.outcome == .first)
        #expect(app.model.result?.gameId == game.id)
        try await waitUntil("listed") { app.model.list[0].best?.score == 0 }
        app.model.replay()
        try await waitUntil("play again") { app.model.screen == .play }
        try await app.finishGame()
        #expect(app.model.result?.best?.outcome == .unchanged)
    }

    @Test func theChosenSpeedIsPlayedRecordedAndListed() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        app.model.settingsState.setSpeed(.fast)
        try await waitUntil("settings speed") { app.model.list[0].speed == .fast }
        app.model.setSpeed(game.id, .double)
        try await waitUntil("own speed") { app.model.list[0].speed == .double }
        app.model.openPrepare(game.id)
        try await waitUntil("play") { app.model.screen == .play }
        #expect(app.model.play?.game.sweep.speed == .double)
        #expect(app.model.play?.game.sweep.passMs == 1_000)
        try await app.finishGame()
        #expect(app.model.result?.song.speed == .double)
        app.model.go(.games)
        try await waitUntil("listed") { app.model.list[0].bests.keys.contains(.double) }
        app.model.openRecords(game.id)
        #expect(app.model.screen == .records)
        try await waitUntil("records") { app.model.records?.shown?.count == 1 }
        #expect(app.model.records?.shown?.first?.speed == .double)
        app.model.go(.games)
        #expect(app.model.records == nil)
    }

    /// Decoded music takes about 10 MB a minute: only the running game may hold it.
    @Test func aStartedGameIsTheOnlyOneThatHoldsTheMusic() async throws {
        let app = try await Harness(tutorialSeen: false)
        let game = try await app.createGame("Song")
        app.model.openPrepare(game.id)
        try await waitUntil("how to") { app.model.screen == .howTo }
        app.model.tutorialDone()
        app.model.tutorialDone()
        #expect(app.audio.games.count == 1 && app.audio.games[0].hasMusic)
        #expect(app.model.play?.song.pcm != nil)
        #expect(app.model.prepare?.pcm == nil)
        try await app.finishGame()
        #expect(app.model.result?.song.pcm == nil)
    }

    @Test func leavingTheGameKeepsNoRecord() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        app.model.openPrepare(game.id)
        try await waitUntil("play") { app.model.screen == .play }
        app.model.play?.start()
        app.model.onHostPaused()
        #expect(app.model.play?.phase == .paused(reason: UiText(.s6_reason_left)))
        app.model.play?.quit()
        app.model.exitPlay()
        #expect(app.model.screen == .games)
        await app.model.loadList()
        #expect(app.model.list[0].best == nil)
    }

    // MARK: Reassigning

    @Test func reassigningFromPrepareContinuesWithTheNewSong() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        app.decoder.failures.withLock { $0.decode = AudioDecodeException("damaged") }
        app.model.openPrepare(game.id)
        try await waitUntil("asked") { app.model.prepare?.alerts == [.missingMusic] }
        app.decoder.failures.withLock { $0.decode = nil }
        app.model.openReassignPicker(game.id)
        #expect(app.model.pickMode == .reassign(gameId: game.id, label: game.label))
        try await app.pick("song", 201_000)
        #expect(app.model.message?.text == UiText(.s1_msg_reassigned) || app.model.screen == .play)
        try await waitUntil("play") { app.model.screen == .play }
        #expect(app.audio.games[0].hasMusic)
        let uri = try #require(app.model.list[0].song?.uri)
        #expect(uri != game.song?.uri)
        #expect(app.model.prepare?.game.song?.uri == uri)
        #expect(app.copies == [uri])
    }

    @Test func aDifferentSongIsAskedAbout() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        app.model.openReassignPicker(game.id)
        try await app.pick("Another", 100_000)
        #expect(app.model.mismatchPrompt?.mismatch == SongMismatch(titleDiffers: true, durationDiffers: true))
        app.model.cancelMismatch()
        #expect(app.model.screen == .songPick)
        try await waitUntil("copy deleted") { app.copies == [game.song!.uri] }

        try await app.pick("Another", 100_000)
        app.model.confirmMismatch()
        try await waitUntil("applied") { app.model.screen == .games }
        #expect(app.model.list[0].title == "Another")
        #expect(app.copies == [app.model.list[0].song!.uri])
    }

    // MARK: Sharing and importing

    private func level(_ app: Harness, _ title: String, name: String = "Level.rubato") throws -> URL {
        let file = LevelFile(
            appVersion: "1.0.0", exportedAt: 1,
            song: LevelSong(title: title, artist: "Friend", fileName: nil, durationMs: 201_000),
            rangeStartMs: DemoChart.rangeStartMs, rangeEndMs: DemoChart.rangeEndMs, chart: DemoChart.build())
        return try app.folder.file(name, LevelFileCodec.encode(file))
    }

    @Test func sharedLevelCanBeImportedWithTheSameSong() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        app.model.openShare(game.id)
        #expect(app.model.sharing?.id == game.id)
        let url = try #require(await app.model.shareURL(game.id))
        app.model.closeShare()
        app.model.onLevelFilePicked(url)
        try await waitUntil("import") { app.model.screen == .importLevel }
        let draft = try #require(app.model.importDraft)
        #expect(draft.song?.uri == game.song?.uri)
        #expect(draft.sameSongTitle == "Song")
        try await waitUntil("compared") { draft.verdict != nil }
        #expect(draft.verdict == .fits(offsetMs: 0))
        #expect(draft.derived.tap == game.tapCount)
        app.model.confirmImport(withSong: true)
        try await waitUntil("imported") { draft.createdId != nil && !draft.busy }
        #expect(app.model.message?.text == UiText(.s12_imported))
        #expect(app.model.list.count == 2)
        #expect(app.model.selectedId == draft.createdId)
        app.model.importedPlay(draft.createdId!)
        try await waitUntil("play") { app.model.screen == .play }
    }

    @Test func importingWithoutASongKeepsTheNames() async throws {
        let app = try await Harness()
        app.model.onLevelFilePicked(try level(app, "Friend's song"))
        try await waitUntil("import") { app.model.importDraft != nil }
        app.model.confirmImport(withSong: true)
        #expect(app.model.importDraft?.busy == false, "no song chosen yet")
        app.model.confirmImport(withSong: false)
        try await waitUntil("imported") { app.model.importDraft?.createdId != nil }
        app.model.closeImport()
        #expect(app.model.list.map(\.title) == ["Friend's song"])
        #expect(app.model.missingIds == [app.model.list[0].id])
    }

    @Test func changingTheSongOfAnImportDropsTheFirstCopy() async throws {
        let app = try await Harness()
        app.model.onLevelFilePicked(try level(app, "Song"))
        try await waitUntil("import") { app.model.importDraft != nil }
        app.model.openImportSongPicker()
        try await app.pick("Song")
        #expect(app.model.screen == .importLevel)
        let first = app.copies
        app.model.openImportSongPicker()
        try await app.pick("SONG", 201_500)
        try await waitUntil("first dropped") { app.copies.count == 1 && app.copies != first }
        app.model.closeImport()
        try await waitUntil("second dropped") { app.copies.isEmpty }
        #expect(app.model.screen == .games)
    }

    @Test func levelsFromAnotherAppAreReadOnceAndNeverInterruptAGame() async throws {
        let app = try await Harness()
        let inbox = app.folder.url.appendingPathComponent("Documents/Inbox")
        try FileManager.default.createDirectory(at: inbox, withIntermediateDirectories: true)
        let url = inbox.appendingPathComponent("a.rubato")
        try FileManager.default.moveItem(at: level(app, "Song"), to: url)
        let game = try await app.createGame("Song")
        app.model.openPrepare(game.id)
        try await waitUntil("play") { app.model.screen == .play }
        app.model.onLevelFilePicked(url)
        try await waitUntil("copy deleted") { !FileManager.default.fileExists(atPath: url.path) }
        #expect(app.model.screen == .play)
    }

    @Test func filesThatAreNotLevelsAreExplained() async throws {
        let app = try await Harness()
        app.model.onLevelFilePicked(try app.folder.file("junk.rubato", "nope"))
        try await waitUntil("message") { app.model.message != nil }
        #expect(app.model.message?.text == UiText(.s12_err_not_level))
        let good = try String(contentsOf: level(app, "Song"), encoding: .utf8)
        let newer = good.replacingOccurrences(of: #""format":1"#, with: #""format":2"#)
        #expect(newer != good)
        app.model.onLevelFilePicked(try app.folder.file("newer.rubato", newer))
        try await waitUntil("message") { app.model.message?.text == UiText(.s12_err_too_new) }
    }

    // MARK: Editing

    private func openEditor(_ app: Harness, _ id: String) async throws -> EditorController {
        app.model.openEditor(id)
        try await waitUntil("editor") { app.model.editor?.songState == .ready }
        #expect(app.model.screen == .edit)
        return app.model.editor!
    }

    private func addTap(_ editor: EditorController) {
        editor.touchDown(0.5, editor.page.yAtTime(editor.page.startMs + 400))
        editor.touchUp()
    }

    @Test func savedEditMarksTheBestRecord() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        app.model.openPrepare(game.id)
        try await waitUntil("play") { app.model.screen == .play }
        try await app.finishGame()
        app.model.go(.games)
        let editor = try await openEditor(app, game.id)
        addTap(editor)
        #expect(editor.isDirty)
        editor.requestExit()
        #expect(editor.showExitDialog)
        editor.saveAndLeave()
        #expect(app.model.screen == .games && app.model.editor == nil)
        try await waitUntil("listed") { app.model.list[0].chartRev == 2 }
        #expect(app.model.list[0].tapCount == game.tapCount + 1)
        #expect(app.model.list[0].chartChanged)
    }

    @Test func editsSurviveLeavingTheAppAsADraft() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        let editor = try await openEditor(app, game.id)
        addTap(editor)
        app.model.onHostStopped()

        try await app.launch()
        #expect(app.model.list[0].chartRev == 1)
        let reopened = try await openEditor(app, game.id)
        try await waitUntil("draft") { reopened.showDraftDialog }
        reopened.resumeDraft()
        #expect(reopened.isDirty)
        #expect(reopened.state.counts.tap == game.tapCount + 1)
        reopened.save()
        reopened.requestExit()
        app.model.openEditor(game.id)
        try await waitUntil("editor") { app.model.editor?.songState == .ready }
        #expect(app.model.editor?.pendingDraft == nil)
    }

    @Test func trialReturnsToTheEditorWithoutARecord() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        let editor = try await openEditor(app, game.id)
        editor.seekTo(6_000)
        editor.requestTrial()
        #expect(app.model.screen == .play)
        #expect(app.model.play?.isTrial == true)
        #expect(app.model.play?.song.rangeStartMs == 6_000)
        #expect(app.model.play?.song.rangeEndMs == 14_000)
        try await app.finishGame()
        #expect(app.model.screen == .edit)
        #expect(app.model.editor === editor)
        #expect(editor.timeMs == 6_000)
        #expect(app.model.result == nil)
        editor.requestTrial()
        app.model.exitPlay()
        #expect(app.model.screen == .edit)
        #expect(try app.model.games.list()[0].best == nil)
    }

    @Test func reassigningInsideTheEditorReloadsTheSong() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        let editor = try await openEditor(app, game.id)
        addTap(editor)
        editor.requestReassign()
        #expect(app.model.screen == .songPick)
        try await app.pick("song", 199_000)
        #expect(app.model.screen == .edit)
        #expect(app.model.editor === editor)
        #expect(editor.songDurationLimit == 199_000)
        #expect(editor.isDirty)
        try await waitUntil("song") { editor.songState == .ready }
    }

    @Test func interruptionStopsTheEditor() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        let editor = try await openEditor(app, game.id)
        editor.play()
        #expect(editor.playing)
        app.audio.watcher?(AudioInterruption(.focusLossTransient))
        #expect(!editor.playing)
    }

    // MARK: Settings and backup

    @Test func languageAndThemeChangeAtOnceAndAreKept() async throws {
        let app = try await Harness()
        #expect(app.localizer.text(.common_chart_changed) == "Level edited")
        app.model.settingsState.setLanguage(.zhHant)
        app.model.settingsState.setTheme("theme_2")
        #expect(app.localizer.text(.common_chart_changed) == "關卡改過")
        #expect(app.model.theme.id == "theme_2")
        app.localizer.setLanguage(.system)
        try await app.launch()
        #expect(app.localizer.language == .zhHant)
        #expect(app.model.theme.id == "theme_2")
    }

    @Test func themeHitSoundAndSettingsReachTheGame() async throws {
        let app = try await Harness()
        app.model.settingsState.setTheme("theme_2")
        app.model.settingsState.setHitSoundBluetooth(true)
        app.model.settingsState.chooseRefresh(.saver)
        let game = try await app.createGame("Song")
        app.model.openPrepare(game.id)
        try await waitUntil("play") { app.model.screen == .play }
        #expect(app.audio.games[0].hitSoundFile?.lastPathComponent == "hit.wav")
        #expect(app.audio.games[0].options.hitOnBluetooth)
        #expect(app.model.play?.options.refresh == .saver)
    }

    @Test func aPressVibratesUnlessTheSettingIsOff() async throws {
        let app = try await Harness()
        let game = try await app.createGame("Song")
        for on in [true, false] {
            app.model.settingsState.setHaptic(on)
            app.vibration.hits = []
            app.model.openPrepare(game.id)
            try await waitUntil("play") { app.model.screen == .play }
            let play = try #require(app.model.play)
            play.start()
            let note = play.game.notes[play.game.order[0]]
            play.onTouch([TouchEvent(timeMs: Double(note.t), pointerId: 0, action: .down, x: note.x, y: note.headY(play.game.sweep))])
            #expect(app.vibration.hits == (on ? [false] : []))
            app.model.exitPlay()
        }
    }

    @Test func restoringReplacesTheListWithoutARestart() async throws {
        let app = try await Harness()
        try await app.createGame("One")
        try await app.createGame("Two")
        app.model.settingsState.setLanguage(.zhHant)
        let backup = app.model.backup
        await backup.load()
        #expect(backup.gameCount == 2)
        let exported = try #require(await backup.exportFile())
        #expect(exported.lastPathComponent == backup.defaultFileName())
        let kept = app.folder.url.appendingPathComponent("kept.rubatobackup")
        try FileManager.default.copyItem(at: exported, to: kept)
        #expect(backup.lastExport == nil)
        backup.exportFinished()
        #expect(backup.lastExport != nil)
        #expect(backup.notice?.text == UiText(.s13_exported))

        app.model.settingsState.setLanguage(.en)
        for game in app.model.list { app.model.deleteGame(game.id) }
        try await waitUntil("deleted") { app.model.list.isEmpty && app.copies.isEmpty }
        let third = try await app.createGame("Three")
        app.model.go(.appSettings)
        await backup.pick(kept)
        #expect(backup.candidate?.gameCount == 2)
        await backup.restore()

        #expect(backup.candidate == nil && !backup.busy)
        #expect(app.model.screen == .games)
        #expect(app.model.message?.text == UiText(.s13_restored, 2))
        #expect(Set(app.model.list.map(\.title)) == ["One", "Two"])
        #expect(app.model.missingIds == Set(app.model.list.map(\.id)))
        #expect(app.localizer.language == .zhHant)
        #expect(!app.copies.contains(third.song!.uri))
        try await app.createGame("Four")
        #expect(app.model.list.count == 3)
    }

    @Test func aWrongBackupFileIsExplained() async throws {
        let app = try await Harness()
        await app.model.backup.pick(try app.folder.file("text.rubatobackup", "hello"))
        #expect(app.model.backup.notice?.text == UiText(.s13_err_not_backup))
        #expect(app.model.backup.candidate == nil)
        await app.model.backup.pick(nil)
        #expect(app.model.backup.notice != nil)
    }
}
