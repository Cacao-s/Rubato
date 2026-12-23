import Testing

@testable import RubatoCore

@Suite struct PlayGameTests {
    private let sweep = Sweep(periodMs: 2_000, originMs: 0, yTop: Geometry.yTop, yBot: Geometry.yBot, firstDir: .down)

    private func game(_ notes: Note..., compensationMs: Double = 0) -> PlayGame {
        let game = PlayGame(
            chart: Chart(
                geometryVersion: Geometry.version,
                timing: Timing(bpm: 120, variable: false, beats: [], bars: []),
                sweep: sweep,
                density: Density(value: 1.0, base: notes.count),
                analyzed: [AnalyzedSpan(startMs: 0, endMs: 20_000, gen: "test", cfg: 1)],
                notes: notes
            ),
            rangeStartMs: 0,
            rangeEndMs: 20_000,
            judgeConfig: JudgeConfig(),
            tPre: .onePass,
            compensationMs: compensationMs
        )
        game.start()
        return game
    }

    private func tap(_ t: Int64, _ x: Double) -> Note { .tap(TapNote(t: t, x: x)) }
    private func hold(_ t: Int64, _ x: Double, _ d: Int64) -> Note { .hold(HoldNote(t: t, x: x, durationMs: d)) }
    private func line(_ t: Int64, _ x: Double, _ points: (Int64, Double)...) -> Note {
        .line(LineNote(t: t, x: x, points: points.map { LinePoint(t: $0.0, x: $0.1) }))
    }

    private func touch(_ t: Double, _ action: TouchAction, _ x: Double, _ noteT: Int64, id: Int = 0) -> TouchEvent {
        TouchEvent(timeMs: t, pointerId: id, action: action, x: x, y: sweep.yAt(noteT))
    }

    @Test func aTapOnTimeScoresAndRingsTheHitSound() {
        let game = game(tap(1_000, 0.3), tap(3_000, 0.7))
        let cues = PlayGame.HitCount()
        game.onTouch([touch(1_010, .down, 0.3, 1_000)], cues: cues)
        #expect(cues.normal == 1)
        let frame = PlayGame.Frame(noteCount: 2)
        game.snapshot(frame, displayMs: 1_050)
        #expect(frame.score == 500_000)
        #expect(frame.combo == 1)
        #expect(frame.effects.count == 1 && frame.effects[0].showText)
        #expect(frame.effects.first?.grade == .perfect)
    }

    @Test func effectsAreOnTheSongTimelineIncludingTheCompensation() {
        let game = game(tap(1_000, 0.3), compensationMs: 80)
        game.onTouch([touch(1_000, .down, 0.3, 1_000)], cues: PlayGame.HitCount())
        let frame = PlayGame.Frame(noteCount: 1)
        game.snapshot(frame, displayMs: 1_100)
        #expect(frame.effects.map(\.bornMs) == [1_080])
    }

    @Test func aMissIsDecidedWhenTimePassesAndDoesNotRing() {
        let game = game(tap(1_000, 0.3))
        let cues = PlayGame.HitCount()
        game.advance({ 1_200 }, cues: cues)
        #expect(cues.normal == 0)
        let frame = PlayGame.Frame(noteCount: 1)
        game.snapshot(frame, displayMs: 1_200)
        #expect(frame.effects.map(\.grade) == [.miss])
        #expect((frame.effects.first?.fadeRadius ?? 0) > 0)
    }

    @Test func aHoldPressedWhenPausedIsJudgedAgainAfterTheRewind() {
        let game = game(hold(5_000, 0.3, 2_000))
        let cues = PlayGame.HitCount()
        game.onTouch([touch(5_000, .down, 0.3, 5_000)], cues: cues)
        #expect(cues.normal == 1)
        game.advance({ 6_000 }, cues: cues)

        let active = game.pause()
        #expect(active == [5_000])
        let from = ResumeRule.resumeFromMs(
            pauseMs: 6_000, sweepPeriodMs: sweep.periodMs, tPre: .onePass, activeStartsMs: active,
            sessionStartMs: game.leadStartMs)
        #expect(from == 3_000)
        game.resume(fromJudgeMs: from, countdownEndMs: 6_000)

        game.advance({ 4_990 }, cues: cues)
        let frame = PlayGame.Frame(noteCount: 1)
        game.snapshot(frame, displayMs: 4_990)
        #expect(frame.combo == 0)
        #expect(!frame.effects.contains { $0.grade == .miss }, "no Miss after the rewind")

        game.onTouch([touch(5_020, .down, 0.3, 5_000)], cues: cues)
        game.advance({ 7_100 }, cues: cues)
        let summary = game.finish()
        #expect(summary.perfect == 1)
        #expect(summary.miss == 0)
    }

    @Test func withoutTheRewindTheVoidedHoldWouldBeAMiss() {
        let game = game(hold(5_000, 0.3, 2_000))
        game.onTouch([touch(5_000, .down, 0.3, 5_000)], cues: PlayGame.HitCount())
        _ = game.pause()
        game.resume(fromJudgeMs: 6_000, countdownEndMs: 6_000)
        game.advance({ 6_100 }, cues: PlayGame.HitCount())
        #expect(game.finish().miss == 1)
    }

    @Test func touchesWhilePausedAreIgnored() {
        let game = game(tap(1_000, 0.3))
        _ = game.pause()
        let cues = PlayGame.HitCount()
        game.onTouch([touch(1_000, .down, 0.3, 1_000)], cues: cues)
        #expect(cues.normal == 0)
        #expect(!game.isRunning)
    }

    @Test func aHoldShowsItsHeadGradeOnlyWhenItEnds() {
        let game = game(hold(1_000, 0.3, 1_000))
        let cues = PlayGame.HitCount()
        game.onTouch([touch(1_070, .down, 0.3, 1_000)], cues: cues)
        #expect(cues.normal == 1, "the hit sound still rings on the press")
        game.advance({ 1_500 }, cues: cues)
        let frame = PlayGame.Frame(noteCount: 1)
        game.snapshot(frame, displayMs: 1_500)
        #expect(frame.states[0] == .active)
        #expect(frame.effects.isEmpty)
        #expect(frame.combo == 0)
        #expect(frame.score == 0)

        game.advance({ 2_050 }, cues: cues)
        #expect(cues.normal == 1)
        game.snapshot(frame, displayMs: 2_050)
        #expect(frame.states[0] == .done)
        #expect(frame.effects.count == 1)
        let effect = frame.effects[0]
        #expect(effect.grade == .great)
        #expect(effect.showText && effect.burst)
        #expect(effect.x == 0.3)
        #expect(close(effect.y, sweep.yAt(Int64(1_000)), 1e-9))
        #expect(effect.bornMs == 2_000)
        #expect(frame.combo == 1)
        #expect(frame.score == 700_000)
    }

    @Test func releasingAHoldEarlyShowsMissRightAway() {
        let game = game(hold(1_000, 0.3, 1_000))
        game.onTouch([touch(1_000, .down, 0.3, 1_000)], cues: PlayGame.HitCount())
        game.onTouch([touch(1_400, .up, 0.3, 1_000)], cues: PlayGame.HitCount())
        let frame = PlayGame.Frame(noteCount: 1)
        game.snapshot(frame, displayMs: 1_400)
        #expect(frame.states[0] == .done)
        #expect(frame.effects.count == 1)
        let effect = frame.effects[0]
        #expect(effect.grade == .miss)
        #expect(effect.showText && effect.fadeRadius > 0 && !effect.burst)
        #expect(effect.bornMs == 1_400)
        #expect(frame.combo == 0)
    }

    @Test func aLineStaysOnScreenWithoutTextUntilItsLastPoint() {
        let game = game(line(1_000, 0.5, (1_200, 0.55), (1_400, 0.6)))
        let cues = PlayGame.HitCount()
        game.onTouch([touch(1_070, .down, 0.5, 1_000)], cues: cues)
        game.onTouch([touch(1_190, .move, 0.55, 1_200)], cues: cues)
        game.advance({ 1_250 }, cues: cues)
        let frame = PlayGame.Frame(noteCount: 1)
        game.snapshot(frame, displayMs: 1_250)
        #expect(frame.states[0] == .active)
        #expect(frame.effects.isEmpty)
        #expect(frame.combo == 0)
        #expect(frame.score == 0)

        game.onTouch([touch(1_390, .move, 0.6, 1_400)], cues: cues)
        game.advance({ 1_450 }, cues: cues)
        #expect(cues.normal == 1)
        #expect(cues.soft == 2)
        game.snapshot(frame, displayMs: 1_450)
        #expect(frame.states[0] == .done)
        #expect(frame.effects.count == 1)
        let effect = frame.effects[0]
        #expect(effect.grade == .great, "the head's grade")
        #expect(effect.showText && effect.burst)
        #expect(effect.x == 0.6)
        #expect(close(effect.y, sweep.yAt(Int64(1_400)), 1e-9))
        #expect(effect.bornMs == 1_400)
        #expect(frame.combo == 3)
        #expect(frame.score == 900_000)
    }

    @Test func liftingOffALineShowsOneMissTextForTheRest() {
        let game = game(line(1_000, 0.5, (1_200, 0.55), (1_400, 0.6), (1_600, 0.65)))
        game.onTouch([touch(1_000, .down, 0.5, 1_000)], cues: PlayGame.HitCount())
        game.onTouch([touch(1_100, .up, 0.5, 1_000)], cues: PlayGame.HitCount())
        let frame = PlayGame.Frame(noteCount: 1)
        game.snapshot(frame, displayMs: 1_100)
        #expect(frame.states[0] == .done)
        let misses = frame.effects.filter { $0.grade == .miss }
        #expect(misses.count == 3)
        #expect(misses.count { $0.showText } == 1)
        #expect(!frame.effects.contains { $0.burst })
        #expect(frame.combo == 0)
        #expect(frame.score == 250_000)
    }

    @Test func aSplitLineSettlesEachHalfWhenThatHalfEnds() {
        let game = game(
            line(1_000, 0.3, (1_500, 0.4), (2_000, 0.5)), line(2_000, 0.5, (2_500, 0.6), (3_000, 0.7)))
        let cues = PlayGame.HitCount()
        let frame = PlayGame.Frame(noteCount: 2)
        game.onTouch([touch(1_000, .down, 0.3, 1_000)], cues: cues)
        game.onTouch([touch(1_490, .move, 0.4, 1_500)], cues: cues)
        game.onTouch([touch(1_990, .move, 0.5, 2_000)], cues: cues)
        game.advance({ 2_050 }, cues: cues)
        game.snapshot(frame, displayMs: 2_050)
        #expect(frame.states[0] == .done)
        #expect(frame.states[1] == .active)
        #expect(frame.effects.map(\.noteIndex) == [0])
        #expect(frame.combo == 3)

        game.onTouch([touch(2_490, .move, 0.6, 2_500)], cues: cues)
        game.onTouch([touch(2_990, .move, 0.7, 3_000)], cues: cues)
        game.advance({ 3_050 }, cues: cues)
        game.snapshot(frame, displayMs: 3_050)
        #expect(frame.states[1] == .done)
        #expect(frame.effects.filter { $0.noteIndex == 1 }.map(\.grade) == [.perfect])
        #expect(frame.combo == 6)
        #expect(cues.normal == 2)
        #expect(cues.soft == 4)
    }

    @Test func theResultIsExactlyWhatTheJudgeComputes() {
        let events = [
            touch(520, .down, 0.2, 500),
            touch(560, .up, 0.2, 500),
            touch(880, .down, 0.8, 800, id: 1),
            touch(1_000, .down, 0.5, 1_000),
            touch(1_190, .move, 0.55, 1_200),
            touch(1_390, .move, 0.9, 1_400),
            touch(1_500, .up, 0.8, 800, id: 1),
            touch(1_590, .move, 0.65, 1_600),
            touch(1_700, .up, 0.65, 1_600),
            touch(2_500, .down, 0.3, 2_500, id: 2),
            touch(2_900, .up, 0.3, 2_500, id: 2),
            touch(3_620, .down, 0.4, 3_500, id: 3),
            touch(3_660, .up, 0.4, 3_500, id: 3),
        ]
        let game = game(
            tap(500, 0.2), hold(800, 0.8, 600), line(1_000, 0.5, (1_200, 0.55), (1_400, 0.6), (1_600, 0.65)),
            tap(1_300, 0.1), hold(2_500, 0.3, 800), tap(3_500, 0.4))
        var frameTime = 0.0
        for event in events {
            while frameTime + 16 <= event.timeMs {
                frameTime += 16
                game.advance({ frameTime }, cues: PlayGame.HitCount())
            }
            game.onTouch([event], cues: PlayGame.HitCount())
        }
        let summary = game.finish()

        let judged = Judge.judge(game.notes, sweep: sweep, events: events, config: game.judgeConfig)
        let inJudgeOrder = ScoreTracker.of(judged.judgments.map(\.grade), totalUnits: judged.unitCount).summary()
        var expected = inJudgeOrder
        expected.maxCombo = summary.maxCombo
        #expect(summary == expected)
        #expect(
            summary
                == ScoreSummary(
                    score: 555_555, rank: summary.rank, maxCombo: summary.maxCombo, perfect: 4, great: 1, good: 1,
                    miss: 3))
        #expect(summary.maxCombo == 2)
        #expect(inJudgeOrder.maxCombo == 4, "judge order would give 4")
    }

    @Test func theMaxComboFollowsWhatTheScreenShowed() {
        let game = game(line(1_000, 0.5, (1_200, 0.55), (1_400, 0.6), (1_600, 0.65)), tap(1_300, 0.1))
        let cues = PlayGame.HitCount()
        game.onTouch([touch(1_000, .down, 0.5, 1_000)], cues: cues)
        game.onTouch([touch(1_190, .move, 0.55, 1_200)], cues: cues)
        game.onTouch([touch(1_390, .move, 0.6, 1_400)], cues: cues)
        game.onTouch([touch(1_590, .move, 0.65, 1_600)], cues: cues)
        game.advance({ 1_650 }, cues: cues)
        let frame = PlayGame.Frame(noteCount: 2)
        game.snapshot(frame, displayMs: 1_650)
        #expect(frame.combo == 4, "the line's four units are shown together after the tap's Miss")
        #expect(game.summary().maxCombo == 4)
        let summary = game.finish()
        #expect(summary.maxCombo == 4, "same as the screen, not the judge order")
        #expect(summary.perfect == 4)
        #expect(summary.miss == 1)
    }

    @Test func restartClearsTheScore() {
        let game = game(tap(1_000, 0.3))
        game.onTouch([touch(1_000, .down, 0.3, 1_000)], cues: PlayGame.HitCount())
        game.restart()
        #expect(game.summary().score == 0)
        #expect(!game.isRunning)
    }

    @Test func leadInStartsOnePassPlusOneSecondBeforeTheRange() {
        #expect(game(tap(1_000, 0.3)).leadStartMs == -3_000)
    }
}
