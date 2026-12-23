import RubatoCore
import RubatoGenerator
import Testing

@testable import RubatoEditing

private func page(_ timeMs: Int64) -> PassPage { PassPage.at(EditFixtures.chart().sweep, timeMs) }

private func line(_ note: Note) throws -> LineNote {
    guard case .line(let line) = note else {
        Issue.record("not a line")
        throw CancellationError()
    }
    return line
}

@Suite struct EditGesturesTests {
    private let builder = GestureBuilder(EditFixtures.chart())
    private let wholeBeats = GestureBuilder(EditFixtures.chart(), snap: .whole)

    @Test func defaultSnapIsHalfABeatQuarterAndOffCanBeChosen() {
        #expect(SnapDivision.default == .half)
        #expect(builder.snapTime(2_100) == 2_000)
        builder.snap = .quarter
        #expect(builder.snapTime(2_100) == 2_125)
        builder.snap = .off
        #expect(builder.snapTime(2_137) == 2_137)
    }

    @Test func snapWithFewerThanTwoBeatsLeavesTheTimeAlone() {
        var bare = EditFixtures.chart()
        bare.timing.beats = [0]
        #expect(GestureBuilder(bare).snapTime(1_234) == 1_234)
    }

    @Test func tapIsSnappedManualAndClamped() {
        let tap = builder.tap(2_100, -3.0)
        #expect(tap.t == 2_000)
        #expect(tap.source == .manual)
        #expect(close(tap.x, Geometry.xMin, 1e-9))
    }

    @Test func pointsNextToThePauseKeyArePushedRightNotRejected() throws {
        let y = EditFixtures.chart().sweep.yAt(Int64(4_000))
        let tap = builder.tap(4_000, 0.06)
        #expect(!Geometry.touchesPause(tap.x, y))
        guard case .added = ChartEditing.add(EditFixtures.state(), .tap(tap)) else {
            Issue.record("not added")
            return
        }
        #expect(builder.holdPaused(4_000, 0.06, nil).x == tap.x)
        guard case .added(_, let added, _) = ChartEditing.add(EditFixtures.state(), manualTap(4_000, 0.06)) else {
            Issue.record("not added")
            return
        }
        #expect(added.x == tap.x)
        let recorder = LineRecorder(wholeBeats, startT: 3_000, startX: 0.3)
        recorder.update(4_000, 0.06)
        let last = try #require(try line(recorder.finish()).points.last)
        #expect(!Geometry.touchesPause(last.x, y))
        #expect(builder.tap(5_000, 0.06).x == 0.06)
    }

    @Test func pageMapsHeightToTimeInBothDirections() {
        let down = page(500)
        #expect(down.startMs == 0)
        #expect(down.endMs == 2_000)
        #expect(down.timeAtY((Geometry.yTop + Geometry.yBot) / 2) == 1_000)
        #expect(down.timeAtY(0.0) == 0)
        let up = page(2_500)
        #expect(up.startMs == 2_000)
        #expect(up.timeAtY((Geometry.yTop + Geometry.yBot) / 2) == 3_000)
        #expect(up.timeAtY(Geometry.yBot) == 2_000)
        #expect(up.endMs == 4_000)
    }

    @Test func pausedHoldWithoutDragIsOneBeatWithDragFollowsTheSnappedEnd() {
        #expect(builder.holdPaused(2_000, 0.5, nil).durationMs == 500)
        #expect(builder.holdPaused(2_000, 0.5, 2_950).durationMs == 1_000)
        #expect(builder.holdPaused(2_000, 0.5, 2_010).durationMs == builder.unitMs(2_000))
    }

    @Test func playingHoldShorterThanHalfABeatBecomesATap() {
        #expect(builder.holdPlaying(2_000, 2_100, 0.5).kind == .tap)
        guard case .hold(let hold) = builder.holdPlaying(2_000, 3_000, 0.5) else {
            Issue.record("not a hold")
            return
        }
        #expect(hold.durationMs == 1_000)
    }

    @Test func gridBetweenListsEachGridLineOnce() {
        #expect(builder.gridBetween(1_600, 3_000) == [1_750, 2_000, 2_250, 2_500, 2_750, 3_000])
        #expect(wholeBeats.gridBetween(2_000, 3_000) == [2_500, 3_000])
        #expect(builder.gridBetween(3_000, 3_000).isEmpty)
    }

    @Test func lineRecordsAPointForEveryGridLineTheFingerCrossesWithInterpolatedX() throws {
        let recorder = LineRecorder(wholeBeats, startT: 2_000, startX: 0.2)
        recorder.update(2_250, 0.3)
        #expect(recorder.preview() == nil)
        recorder.update(3_000, 0.8)
        let result = try line(recorder.finish())
        #expect(result.t == 2_000)
        #expect(result.points.map(\.t) == [2_500, 3_000])
        #expect(close(result.points[0].x, 0.3 + (0.8 - 0.3) * (250.0 / 750.0), 1e-9))
        #expect(close(result.points[1].x, 0.8, 1e-9))
        #expect(result.source == .manual)
    }

    @Test func draggingBackwardsAddsNothing() throws {
        let recorder = LineRecorder(wholeBeats, startT: 2_000, startX: 0.2)
        recorder.update(3_000, 0.5)
        let count = try #require(recorder.preview()).points.count
        recorder.update(2_400, 0.9)
        recorder.update(2_800, 0.1)
        #expect(recorder.preview()?.points.count == count)
        recorder.update(3_500, 0.6)
        #expect(recorder.preview()?.points.count == count + 1)
    }

    @Test func aLineWithOnlyItsHeadIsATap() {
        let recorder = LineRecorder(wholeBeats, startT: 2_000, startX: 0.5)
        recorder.update(2_100, 0.5)
        #expect(recorder.finish().kind == .tap)
    }

    @Test func hitTestFindsATapHeadWithinTheRadiusIgnoresOtherPasses() {
        let first = page(500)
        let tap = EditFixtures.auto(1_000, 0.5)
        let y = first.yAtTime(1_000)
        #expect(NoteHitTest.find([tap], page: first, x: 0.5, y: y, hitRadius: 0.08) == tap)
        #expect(NoteHitTest.find([tap], page: first, x: 0.8, y: y, hitRadius: 0.08) == nil)
        let next = page(2_500)
        #expect(NoteHitTest.find([tap], page: next, x: 0.5, y: next.yAtTime(3_000), hitRadius: 0.08) == nil)
    }

    @Test func hitTestOnALineAnywhereFindsTheWholeLineOnAHoldBarToo() {
        let first = page(500)
        let drawn = Note.line(
            ChartEditing.manualLine(0, 0.2, [LinePoint(t: 500, x: 0.4), LinePoint(t: 1_000, x: 0.6)]))
        let midY = (first.yAtTime(0) + first.yAtTime(500)) / 2
        #expect(NoteHitTest.find([drawn], page: first, x: 0.3, y: midY, hitRadius: 0.05) == drawn)
        let hold = Note.hold(ChartEditing.manualHold(1_000, 0.7, 500))
        let barMiddleY = first.yAtTime(1_000) + 0.08
        #expect(NoteHitTest.find([hold], page: first, x: 0.7, y: barMiddleY, hitRadius: 0.05) != nil)
        #expect(NoteHitTest.find([hold], page: first, x: 0.1, y: first.yAtTime(1_000), hitRadius: 0.05) == nil)
    }
}

@Suite struct GridStepTests {
    @Test func oneStepMovesToTheNeighbouringGridLineOfTheCurrentSnapUnit() {
        let builder = GestureBuilder(EditFixtures.chart())
        #expect(builder.nextGrid(2_000) == 2_250)
        #expect(builder.nextGrid(2_100) == 2_250)
        #expect(builder.prevGrid(2_000) == 1_750)
        #expect(builder.prevGrid(2_100) == 2_000)
        builder.snap = .quarter
        #expect(builder.nextGrid(2_000) == 2_125)
    }
}

@Suite struct HugeBeatGapTests {
    @Test(.timeLimit(.minutes(1))) func steppingAcrossAHugeBeatGapStaysBounded() {
        var chart = EditFixtures.chart()
        chart.timing.beats = [0, 500, 1_000_000_000]
        chart.timing.bars = []
        let builder = GestureBuilder(chart)
        #expect(builder.nextGrid(500) == 500_000_250)
        #expect(builder.prevGrid(1_000_000_000) == 500_000_250)
        #expect(builder.nextGrid(1_000_000_000) > 1_000_000_000)
    }
}
