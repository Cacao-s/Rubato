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
}
