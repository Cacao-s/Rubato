import RubatoCore
import RubatoGenerator
import Testing

@testable import RubatoEditing

private func auto(_ t: Int64, _ x: Double) -> Note { EditFixtures.auto(t, x) }

private func state(_ notes: [Note] = []) -> EditState { EditFixtures.state(notes) }

private struct Added {
    let state: EditState
    let note: Note
    let exceedsFingers: Bool
}

private func added(_ result: AddResult, sourceLocation: SourceLocation = #_sourceLocation) throws -> Added {
    guard case .added(let state, let note, let exceeds) = result else {
        Issue.record("not added", sourceLocation: sourceLocation)
        throw CancellationError()
    }
    return Added(state: state, note: note, exceedsFingers: exceeds)
}

private func rejected(
    _ result: AddResult, sourceLocation: SourceLocation = #_sourceLocation
) throws -> (reason: AddRejection, blockers: [Note]) {
    guard case .rejected(let reason, _, let blockers) = result else {
        Issue.record("not rejected", sourceLocation: sourceLocation)
        throw CancellationError()
    }
    return (reason, blockers)
}

@Suite struct ChartEditingTests {
    @Test func addATapMarksItManualAndKeepsOrder() throws {
        let result = try added(ChartEditing.add(state([auto(4_000, 0.5)]), manualTap(2_000, 0.3)))
        #expect(result.state.chart.notes.map(\.t) == [2_000, 4_000])
        #expect(result.note.source == .manual)
        #expect(result.state.manualCount == 1)
    }

    @Test func xOutsideTheSafeAreaIsClampedNotRejected() throws {
        let note = ChartEditing.manualTap(2_000, 0.01)
        #expect(close(note.x, 0.054, 1e-9))
        _ = try added(ChartEditing.add(state(), .tap(note)))
        #expect(close(ChartEditing.manualTap(2_000, 1.5).x, 0.946, 1e-9))
    }

    @Test func addingOnTopOfAnExistingPointIsADuplicate() throws {
        let result = try rejected(ChartEditing.add(state([auto(2_000, 0.5)]), manualTap(2_000, 0.5)))
        #expect(result.reason == .duplicate)
    }

    @Test func tapTooCloseToANeighbourIsRejectedAndBlockersAreReported() throws {
        let s = state([auto(2_000, 0.5)])
        let result = try rejected(ChartEditing.add(s, manualTap(2_000, 0.55)))
        #expect(result.reason == .tooClose)
        #expect(result.blockers == s.playable)
    }

    @Test func aHoldBarCoveringALaterTapIsRejected() throws {
        let hold = Note.hold(ChartEditing.manualHold(2_000, 0.5, 1_000))
        let result = try rejected(ChartEditing.add(state([auto(2_500, 0.5)]), hold))
        #expect(result.reason == .coversOthers)
    }

    @Test func aTapUnderAnExistingHoldBarIsRejectedAsCovered() throws {
        let hold = Note.hold(ChartEditing.manualHold(2_000, 0.5, 1_000))
        let s = try added(ChartEditing.add(state(), hold)).state
        let result = try rejected(ChartEditing.add(s, manualTap(2_500, 0.5)))
        #expect(result.reason == .coveredByLong)
    }

    @Test func eleventhSimultaneousManualPointIsRejectedTenFit() throws {
        var s = state()
        for i in 0..<10 {
            s = try added(ChartEditing.add(s, manualTap(5_000, 0.06 + Double(i) * 0.08))).state
        }
        #expect(s.manualCount == 10)
        let eleventh = try rejected(ChartEditing.add(s, manualTap(5_000, 0.9)))
        #expect(eleventh.reason == .tooManySimultaneous)
    }

    @Test func pointOutsideTheRangeIsRejected() throws {
        let result = try rejected(ChartEditing.add(state(), manualTap(31_000, 0.5)))
        #expect(result.reason == .outOfRange)
    }

    @Test func fingerLimitNoticeOnlyWhenTheNewPointCrossesIt() throws {
        var s = state()
        for x in [0.2, 0.5, 0.8] {
            s = try added(ChartEditing.add(s, manualTap(4_000, x), maxFingers: 3)).state
        }
        let fourth = try added(ChartEditing.add(s, manualTap(4_000, 0.35), maxFingers: 3))
        #expect(fourth.exceedsFingers)
        let fifth = try added(ChartEditing.add(fourth.state, manualTap(4_000, 0.65), maxFingers: 3))
        #expect(!fifth.exceedsFingers)
        let unknown = try added(ChartEditing.add(s, manualTap(4_000, 0.35)))
        #expect(!unknown.exceedsFingers)
    }

    @Test func removingAnAutoPointLowersDensityBaseRemovingAManualPointDoesNot() throws {
        let s = state([auto(2_000, 0.3), auto(4_000, 0.6)])
        #expect(s.chart.density.base == 2)
        let removed = ChartEditing.remove(s, s.chart.notes[0])
        #expect(removed.chart.density.base == 1)
        #expect(removed.chart.notes.count == 1)

        let withManual = try added(ChartEditing.add(removed, manualTap(8_000, 0.5))).state
        let manual = try #require(withManual.chart.notes.first { $0.source == .manual })
        let afterManual = ChartEditing.remove(withManual, manual)
        #expect(afterManual.chart.density.base == 1)
    }

    @Test func removingALineRemovesTheWholeLine() throws {
        let line = Note.line(
            LineNote(
                t: 2_000, x: 0.3, points: [LinePoint(t: 2_250, x: 0.32), LinePoint(t: 2_500, x: 0.34)],
                source: .manual))
        let s = try added(ChartEditing.add(state(), line)).state
        #expect(s.chart.notes.count == 1)
        let removed = ChartEditing.remove(s, s.chart.notes[0])
        #expect(removed.chart.notes.isEmpty)
    }

    @Test func removeOfAPointNotInTheChartChangesNothing() {
        let s = state([auto(2_000, 0.3)])
        #expect(ChartEditing.remove(s, .tap(TapNote(t: 1, x: 0.5))) === s)
    }

    @Test func densitySliderLeavesManualPointsAloneAndNeverRefillsDeletedOnes() throws {
        let autos = (0..<20).map {
            EditFixtures.auto(2_000 + Int64($0) * 1_000, $0 % 2 == 0 ? 0.3 : 0.7, importance: 1.0 - Double($0) * 0.01)
        }
        var s = state(autos)
        s = try added(ChartEditing.add(s, manualTap(3_500, 0.5))).state
        let manual = try #require(s.chart.notes.first { $0.source == .manual })
        let deleted = try #require(s.chart.notes.first { $0.source == .auto && $0.t == 5_000 })
        s = ChartEditing.remove(s, deleted)
        #expect(s.chart.density.base == 19)

        let down = ChartEditing.applyDensity(s, 0.5).state
        #expect(down.autoCount < 19)
        #expect(down.chart.notes.contains(manual))

        let back = ChartEditing.applyDensity(down, 1.0).state
        #expect(back.autoCount == 19)
        #expect(!back.chart.notes.contains { $0.source == .auto && $0.t == 5_000 })
        #expect(back.chart.notes.contains(manual))
    }

    @Test func raisingTheSliderWithNothingToAddReportsMaxedOut() {
        let result = ChartEditing.applyDensity(state([auto(2_000, 0.3), auto(4_000, 0.6)]), 2.0)
        #expect(result.maxedOut)
    }

    @Test func holdNoteKeepsItsType() throws {
        let hold = Note.hold(ChartEditing.manualHold(2_000, 0.5, 500))
        let s = try added(ChartEditing.add(state(), hold)).state
        #expect(s.chart.notes.map(\.kind) == [.hold])
        #expect(s.counts.hold == 1)
    }
}
