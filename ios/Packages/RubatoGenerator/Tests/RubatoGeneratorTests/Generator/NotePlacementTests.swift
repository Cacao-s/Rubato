import RubatoCore
import Testing

@testable import RubatoGenerator

struct NotePlacementTests {
    private let sweep: Sweep
    private let placement: NotePlacement

    init() {
        sweep = Sweep(periodMs: 2_000, originMs: 0, yTop: Geometry.yTop, yBot: Geometry.yBot, firstDir: .down)
        placement = NotePlacement(sweep)
    }

    private func tap(_ t: Int64, _ x: Double) -> Note { .tap(TapNote(t: t, x: x, source: .manual)) }

    private func hold(_ t: Int64, _ x: Double, _ durationMs: Int64) -> Note {
        .hold(HoldNote(t: t, x: x, durationMs: durationMs, source: .manual))
    }

    private func line(_ t: Int64, _ x: Double, _ points: [(Int64, Double)]) -> Note {
        .line(LineNote(t: t, x: x, points: points.map { LinePoint(t: $0.0, x: $0.1) }, source: .manual))
    }

    @Test func targetsMustStayInsideTheEdges() {
        #expect(placement.check(tap(500, 0.02), []).problem == .outOfBounds)
        #expect(placement.check(tap(500, Geometry.xMin), []).ok)
        #expect(placement.check(line(500, 0.5, [(600, 0.7), (700, 0.99)]), []).problem == .outOfBounds)
        #expect(NotePlacement.clampX(1.2) == Geometry.xMax)
        #expect(placement.check(hold(1_500, 0.5, 3_000), []).ok)
    }

    @Test func targetsMustStayClearOfThePauseKey() {
        let clear = Geometry.pauseClearX(sweep.yAt(Int64(0)))
        #expect(placement.check(tap(0, Geometry.xMin), []).problem == .outOfBounds)
        #expect(placement.check(hold(0, 0.1, 500), []).problem == .outOfBounds)
        #expect(placement.check(tap(0, clear), []).ok)
        #expect(placement.check(tap(500, Geometry.xMin), []).ok)
        let upLine = line(3_700, 0.3, [(3_850, 0.25), (4_000, Geometry.xMin)])
        #expect(placement.check(upLine, []).problem == .outOfBounds)
        #expect(placement.check(hold(3_400, Geometry.xMin, 1_000), []).ok)
    }

    @Test func clearOfPausePushesTargetsRightInsteadOfRejecting() throws {
        let clear = Geometry.pauseClearX(sweep.yAt(Int64(0)))
        let pushed = placement.clearOfPause(tap(0, Geometry.xMin))
        #expect(pushed.x >= clear && pushed.x < clear + 0.001)
        #expect(placement.check(pushed, []).ok)
        let low = tap(500, Geometry.xMin)
        #expect(placement.clearOfPause(low) == low)
        let cleared = placement.clearOfPause(line(3_700, 0.3, [(3_850, 0.25), (4_000, Geometry.xMin)]))
        #expect(cleared.x == 0.3)
        let points = try #require(cleared.asLine?.points)
        #expect(points[0].x == 0.25)
        #expect(!Geometry.touchesPause(points[1].x, sweep.yAt(Int64(4_000))))
        #expect(placement.inBounds(cleared))
    }

    @Test func generatorNeverPlacesOnThePauseKey() throws {
        let placer = Placer(placement, PlacementConfig())
        let top = try #require(placer.best(NoteSpec(0, .tap, 0.8, targetX: [0.0])))
        #expect(!Geometry.touchesPause(top.x, sweep.yAt(Int64(0))))
        let lower = try #require(placer.best(NoteSpec(500, .tap, 0.8, targetX: [0.0])))
        #expect(lower.x < top.x)
        let candidate = try #require(placer.best(NoteSpec(4_000, .tap, 0.3, targetX: [0.0]), requireFit: false))
        #expect(!Geometry.touchesPause(candidate.x, sweep.yAt(Int64(4_000))))
    }

    @Test func tapsMayOverlapALittle() {
        let base = tap(500, 0.5)
        #expect(placement.check(tap(500, 0.56), [base]).ok)
        let tooClose = placement.check(tap(500, 0.55), [base])
        #expect(tooClose.problem == .tooClose)
        #expect(tooClose.blockers == [base])
        #expect(placement.check(tap(2_500, 0.5), [tap(500, 0.5)]).ok)
    }

    @Test func holdBarsMustNotCoverNotesToPress() {
        let bar = hold(0, 0.5, 1_000)
        let onBar = tap(500, 0.5)
        let covered = placement.check(onBar, [bar])
        #expect(covered.problem == .coveredByLong)
        #expect(covered.blockers == [bar])
        #expect(placement.check(bar, [onBar]).problem == .coversOthers)
        #expect(placement.check(tap(500, 0.62), [bar]).ok)
        #expect(placement.check(tap(2_900, 0.5), [bar]).problem == .coveredByLong)
        #expect(placement.check(tap(3_100, 0.5), [bar]).ok)
    }

    @Test func linesMustNotCoverNotesToPress() {
        let line = line(0, 0.3, [(250, 0.4), (500, 0.5)])
        #expect(placement.check(tap(125, 0.35), [line]).problem == .coveredByLong)
        #expect(placement.check(tap(125, 0.7), [line]).ok)
    }

    @Test func simultaneousLimitCountsPressesAndHeldNotes() {
        let pair = [tap(1_000, 0.2), tap(1_000, 0.8)]
        let third = tap(1_020, 0.5)
        let crowded = placement.check(third, pair, maxSimultaneous: 2)
        #expect(crowded.problem == .tooManySimultaneous)
        #expect(crowded.blockers == pair)
        #expect(placement.check(third, pair, maxSimultaneous: 10).ok)
        let held = hold(0, 0.2, 2_000)
        #expect(!placement.check(tap(1_500, 0.8), [held, tap(1_500, 0.5)], maxSimultaneous: 2).ok)
        #expect(placement.check(tap(1_500, 0.8), [held], maxSimultaneous: 2).ok)
    }

    @Test func flatLinesAreRejectedWithTheirOwnProblem() {
        let flat = line(500, 0.2, [(700, 0.6)])
        #expect(placement.check(flat, []).problem == .lineTooFlat)
        #expect(placement.isTooFlat(flat))
        #expect(placement.check(line(500, 0.2, [(700, 0.25)]), []).ok)
        #expect(placement.check(line(500, 0.2, [(700, 0.2)]), []).ok)
        #expect(!placement.isTooFlat(tap(500, 0.5)))
        #expect(placement.check(line(500, 0.2, [(700, 0.99)]), []).problem == .outOfBounds)
    }
}
