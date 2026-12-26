import RubatoCore
import Testing

@testable import RubatoEditing

private func added(_ s: EditState, _ t: Int64, _ x: Double = 0.5) -> EditState {
    guard case .added(let state, _, _) = ChartEditing.add(s, manualTap(t, x)) else {
        Issue.record("not added at \(t)")
        return s
    }
    return state
}

private func state(_ notes: [Note], end: Int64 = EditFixtures.rangeEnd) -> EditState {
    EditFixtures.state(notes, end: end)
}

private func one(_ t: Int64 = 2_000) -> [Note] { [EditFixtures.auto(t, 0.5)] }

private let forty = (0..<40).map { EditFixtures.auto(1_000 + Int64($0) * 500, $0 % 2 == 0 ? 0.3 : 0.7) }

@Suite struct EditSessionTests {
    @Test func freshSessionIsCleanAndCannotUndoOrRedo() {
        let session = EditSession(state(one()))
        #expect(!session.isDirty)
        #expect(!session.canUndo)
        #expect(!session.canRedo)
        #expect(session.difficultyDelta == 0)
    }

    @Test func commitThenUndoThenRedoWalksTheHistory() {
        let session = EditSession(state(one()))
        session.commit(added(session.state, 4_000))
        session.commit(added(session.state, 6_000))
        #expect(session.state.playable.count == 3)
        #expect(session.undo())
        #expect(session.state.playable.count == 2)
        #expect(session.undo())
        #expect(session.state.playable.count == 1)
        #expect(!session.undo())
        #expect(session.redo())
        #expect(session.redo())
        #expect(session.state.playable.count == 3)
        #expect(!session.redo())
    }

    @Test func aNewCommitClearsRedo() {
        let session = EditSession(state(one()))
        session.commit(added(session.state, 4_000))
        session.undo()
        #expect(session.canRedo)
        session.commit(added(session.state, 8_000))
        #expect(!session.canRedo)
    }

    @Test func historyKeepsAtMost100Steps() {
        let session = EditSession(state(one(500), end: 1_000_000))
        for i in 1...120 {
            session.commit(added(session.state, 1_000 + Int64(i) * 3_000, 0.3 + Double(i % 5) * 0.1))
        }
        var undone = 0
        while session.undo() { undone += 1 }
        #expect(undone == 100)
        #expect(session.state.playable.count == 21)
    }

    @Test func dirtyFollowsTheSavedStepNotTheNumberOfEdits() {
        let session = EditSession(state(one()))
        session.commit(added(session.state, 4_000))
        #expect(session.isDirty)
        session.undo()
        #expect(!session.isDirty)
        session.redo()
        #expect(session.isDirty)
        session.markSaved()
        #expect(!session.isDirty)
        session.undo()
        #expect(session.isDirty)
        session.redo()
        #expect(!session.isDirty)
    }

    @Test func aDraftSessionStartsDirtyEvenBeforeAnyEdit() {
        let session = EditSession(state(one()), startDirty: true)
        #expect(session.isDirty)
        session.markSaved()
        #expect(!session.isDirty)
    }

    @Test func cannotSaveWithoutAnyPointCanWithOne() {
        let s = state(one())
        let session = EditSession(s)
        #expect(session.canSave)
        session.commit(ChartEditing.remove(s, s.chart.notes[0]))
        #expect(!session.canSave)
        session.undo()
        #expect(session.canSave)
    }

    @Test func hiddenPointsOutsideTheRangeDoNotCountForSaving() {
        #expect(!EditSession(state(one(40_000))).canSave)
    }

    @Test func difficultyDeltaFollowsTheCurrentStep() {
        let session = EditSession(state(forty))
        session.commit(ChartEditing.applyDensity(session.state, 0.5).state)
        #expect(session.difficultyDelta < 0)
        session.undo()
        #expect(session.difficultyDelta == 0)
    }

    @Test func resumedDraftComparesDifficultyWithTheSavedChart() {
        let saved = state(forty)
        let draft = ChartEditing.applyDensity(saved, 0.5).state
        let session = EditSession(draft, startDirty: true, baseDifficulty: saved.difficulty)
        #expect(session.openedDifficulty == saved.difficulty)
        #expect(session.difficultyDelta == draft.difficulty - saved.difficulty)
        #expect(session.difficultyDelta < 0)
    }

    @Test func theLevelMovesWithTheSongIncludingEveryStepBack() throws {
        let session = EditSession(EditFixtures.state([EditFixtures.auto(2_000, 0.5), EditFixtures.auto(9_000, 0.5)]))
        session.commit(added(session.state, 4_000))
        session.commit(added(session.state, 6_000))
        session.undo()
        session.shift(byMs: 700)
        #expect(session.state.playable.map(\.t) == [2_700, 4_700, 9_700])
        #expect(session.state.rangeStartMs == 700 && session.state.rangeEndMs == EditFixtures.rangeEnd + 700)
        #expect(session.isDirty)
        session.redo()
        #expect(session.state.playable.map(\.t) == [2_700, 4_700, 6_700, 9_700])
        session.undo()
        session.undo()
        #expect(!session.isDirty && session.state.playable.map(\.t) == [2_700, 9_700])
        try ChartValidator.requireValid(session.state.chart)
    }

    @Test func whatFallsBeforeTheSongIsLeftOut() throws {
        let line = Note.line(LineNote(t: 3_000, x: 0.3, points: [LinePoint(t: 3_800, x: 0.5)], source: .manual))
        let state = EditFixtures.state([EditFixtures.auto(1_000, 0.5), line, .hold(HoldNote(t: 5_000, x: 0.5, durationMs: 900, source: .manual))])
        let moved = try #require(state.shifted(byMs: -2_500))
        #expect(moved.rangeStartMs == 0 && moved.rangeEndMs == EditFixtures.rangeEnd - 2_500)
        #expect(moved.playable.map(\.t) == [500, 2_500] && moved.playable.map(\.endMs) == [1_300, 3_400])
        #expect(moved.chart.analyzed.map(\.startMs) == [0])
        #expect(moved.chart.sweep.yAt(Int64(500)) == state.chart.sweep.yAt(Int64(3_000)))
        try ChartValidator.requireValid(moved.chart)
        #expect(ChartValidator.rangeProblems(moved.chart, rangeStartMs: 0, rangeEndMs: moved.rangeEndMs).isEmpty)
    }

    @Test func aLevelThatWouldBecomeTooShortDoesNotMove() {
        #expect(EditFixtures.state(one(25_000)).shifted(byMs: -21_000) == nil)
        #expect(EditFixtures.state(one(2_000)).shifted(byMs: -5_000) == nil, "no note left")
    }
}
