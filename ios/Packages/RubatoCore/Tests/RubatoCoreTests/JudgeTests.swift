import Testing

@testable import RubatoCore

@Suite struct JudgeTests {
    private let sweep = Sweep(periodMs: 2000, originMs: 0, yTop: Geometry.yTop, yBot: Geometry.yBot, firstDir: .down)

    private func tap(_ t: Int64, _ x: Double) -> Note { .tap(TapNote(t: t, x: x, source: .manual)) }
    private func hold(_ t: Int64, _ x: Double, _ d: Int64) -> Note {
        .hold(HoldNote(t: t, x: x, durationMs: d, source: .manual))
    }
    private func line(_ t: Int64, _ x: Double, _ points: (Int64, Double)...) -> Note {
        .line(LineNote(t: t, x: x, points: points.map { LinePoint(t: $0.0, x: $0.1) }, source: .manual))
    }

    private func points(_ note: Note) -> [LinePoint] {
        guard case .line(let line) = note else { return [] }
        return line.points
    }

    private func y(_ t: Int64) -> Double { sweep.yAt(t) }
    private func down(_ time: Double, _ x: Double, _ y: Double, id: Int = 0) -> TouchEvent {
        TouchEvent(timeMs: time, pointerId: id, action: .down, x: x, y: y)
    }
    private func move(_ time: Double, _ x: Double, _ y: Double, id: Int = 0) -> TouchEvent {
        TouchEvent(timeMs: time, pointerId: id, action: .move, x: x, y: y)
    }
    private func up(_ time: Double, id: Int = 0, x: Double = 0, y: Double = 0) -> TouchEvent {
        TouchEvent(timeMs: time, pointerId: id, action: .up, x: x, y: y)
    }
    private func downOn(_ note: Note, _ time: Double, id: Int = 0) -> TouchEvent {
        down(time, note.x, y(note.t), id: id)
    }
    private func moveOn(_ point: LinePoint, _ time: Double, id: Int = 0) -> TouchEvent {
        move(time, point.x, y(point.t), id: id)
    }

    private func judge(_ notes: [Note], _ events: TouchEvent..., config: JudgeConfig = JudgeConfig()) -> JudgeResult {
        Judge.judge(notes, sweep: sweep, events: events, config: config)
    }

    private func grades(_ result: JudgeResult) -> [Grade] { result.judgments.map(\.grade) }
    private func session(_ notes: [Note]) -> JudgeSession { JudgeSession(notes, sweep: sweep) }

    @Test func tapGradeFollowsTheTimingWindows() {
        let note = tap(1000, 0.5)
        let cases: [(Double, Grade)] = [
            (0, .perfect), (50, .perfect), (-50, .perfect),
            (50.5, .great), (-100, .great), (100, .great),
            (100.5, .good), (-150, .good), (150, .good),
            (150.5, .miss), (-150.5, .miss),
        ]
        for (offset, grade) in cases {
            let result = judge([note], downOn(note, 1000 + offset), up(1000 + offset + 50))
            #expect(result.gradeOf(noteIndex: 0) == grade, "offset \(offset)")
            if grade != .miss { #expect(close(result.judgments[0].offsetMs!, offset, 1e-9)) }
        }
    }

    @Test func tapMissesWhenNotPressedOrPressedOutsideTheHitArea() {
        let note = tap(1000, 0.5)
        let noTouch = judge([note])
        #expect(grades(noTouch) == [.miss])
        #expect(noTouch.judgments[0].timeMs == 1150)
        #expect(noTouch.judgments[0].offsetMs == nil)

        let radius = Geometry.hitRadius
        #expect(judge([note], down(1000, 0.5, y(1000) + radius * 0.99)).gradeOf(noteIndex: 0) == .perfect)
        #expect(judge([note], down(1000, 0.5, y(1000) + radius * 1.01)).gradeOf(noteIndex: 0) == .miss)
        #expect(judge([note], down(1000, 0.55, y(1000))).gradeOf(noteIndex: 0) == .miss)
    }

    @Test func missIsDecidedOnlyAfterTheGoodWindowPasses() {
        let session = session([tap(1000, 0.5)])
        #expect(session.advanceTo(1150).isEmpty)
        #expect(session.state(0) == .pending)
        let events = session.advanceTo(1150.5)
        #expect(
            events == [.judged(Judgment(noteIndex: 0, pointIndex: 0, grade: .miss, timeMs: 1150, offsetMs: nil))])
        #expect(session.isFinished)
    }

    @Test func moveAndUpNeverHitATap() {
        let note = tap(1000, 0.5)
        let result = judge([note], down(800, 0.9, 0.2), move(1000, 0.5, y(1000)), up(1010, x: 0.5, y: y(1000)))
        #expect(grades(result) == [.miss])
    }

    @Test func oneFingerHitsOnlyOneNote() {
        let result = judge([tap(1000, 0.50), tap(1000, 0.52)], down(1000, 0.515, y(1000)))
        #expect(result.gradeOf(noteIndex: 1) == .perfect)
        #expect(result.gradeOf(noteIndex: 0) == .miss)
    }

    @Test func twoFingersHitTwoNotesAtTheSameTime() {
        let left = tap(1000, 0.3)
        let right = tap(1000, 0.7)
        let result = judge(
            [left, right], downOn(left, 1000, id: 0), downOn(right, 1010, id: 1), up(1050, id: 0), up(1050, id: 1))
        #expect(result.gradeOf(noteIndex: 0) == .perfect)
        #expect(result.gradeOf(noteIndex: 1) == .perfect)
    }

    @Test func earliestNoteIsHitFirst() {
        let result = judge(
            [tap(1000, 0.5), tap(1100, 0.5)],
            down(1060, 0.5, (y(1000) + y(1100)) / 2, id: 0),
            down(1100, 0.5, y(1100), id: 1))
        #expect(result.gradeOf(noteIndex: 0) == .great)
        #expect(result.gradeOf(noteIndex: 1) == .perfect)
    }

    @Test func holdHeldToTheEndKeepsTheHeadGradeAndCountsAtTheEnd() {
        let note = hold(1000, 0.5, 1000)
        let session = session([note])
        let pressed = session.onTouch(downOn(note, 1070))
        #expect(pressed == [.holdPressed(noteIndex: 0, grade: .great, offsetMs: 70, timeMs: 1070)])
        #expect(session.state(0) == .active)
        #expect(session.activeHoldGrade(0) == .great)
        #expect(session.judgments.isEmpty)

        #expect(session.advanceTo(1999).isEmpty)
        let ended = session.advanceTo(2000)
        #expect(ended == [.judged(Judgment(noteIndex: 0, pointIndex: 0, grade: .great, timeMs: 2000, offsetMs: 70))])
        #expect(session.onTouch(up(2100)).isEmpty)
    }

    @Test func holdReleasedBeforeTheBarDisappearsIsMiss() {
        let note = hold(1000, 0.5, 1000)
        let early = judge([note], downOn(note, 1000), up(1999))
        #expect(grades(early) == [.miss])
        #expect(early.judgments[0].timeMs == 1999)
        #expect(grades(judge([note], downOn(note, 1000), up(2000))) == [.perfect])
    }

    @Test func holdReleaseToleranceIsAParameter() {
        let note = hold(1000, 0.5, 1000)
        let lenient = JudgeConfig(holdReleaseToleranceMs: 100)
        #expect(grades(judge([note], downOn(note, 1000), up(1900), config: lenient)) == [.perfect])
        #expect(grades(judge([note], downOn(note, 1000), up(1899), config: lenient)) == [.miss])
    }

    @Test func holdNotPressedIsMiss() {
        #expect(grades(judge([hold(1000, 0.5, 1000)])) == [.miss])
    }

    @Test func holdAndTapAtTheSameTimeWithTwoFingers() {
        let held = hold(1000, 0.3, 1000)
        let tapped = tap(1500, 0.7)
        let result = judge(
            [held, tapped], downOn(held, 1000, id: 0), downOn(tapped, 1500, id: 1), up(1520, id: 1), up(2050, id: 0))
        #expect(result.judgments.map(\.noteIndex) == [1, 0])
        #expect(grades(result) == [.perfect, .perfect])
    }

    @Test func twoHoldsReleasedSeparately() {
        let left = hold(1000, 0.3, 1000)
        let right = hold(1000, 0.7, 1000)
        let result = judge(
            [left, right], downOn(left, 1000, id: 0), downOn(right, 1000, id: 1), up(1500, id: 1), up(2000, id: 0))
        #expect(result.gradeOf(noteIndex: 0) == .perfect)
        #expect(result.gradeOf(noteIndex: 1) == .miss)
    }

    private var drawn: Note { line(1000, 0.30, (1250, 0.35), (1500, 0.40), (1750, 0.45)) }

    @Test func lineFollowedToTheEndIsAllPerfect() {
        let p = points(drawn)
        let result = judge(
            [drawn], downOn(drawn, 1000), moveOn(p[0], 1240), moveOn(p[1], 1490), moveOn(p[2], 1740), up(1800))
        #expect(grades(result) == [.perfect, .perfect, .perfect, .perfect])
        #expect(result.judgments.map(\.pointIndex) == [0, 1, 2, 3])
        #expect(result.judgments.map(\.timeMs) == [1000, 1250, 1500, 1750])
        #expect(result.unitCount == drawn.unitCount)
    }

    @Test func liftingMidLineMissesTheRest() {
        let result = judge([drawn], downOn(drawn, 1030), moveOn(points(drawn)[0], 1240), up(1400))
        #expect(grades(result) == [.perfect, .perfect, .miss, .miss])
        #expect(result.judgments.map(\.timeMs) == [1030, 1250, 1400, 1400])
    }

    @Test func strayingFromALinePointMissesOnlyThatPoint() {
        let p = points(drawn)
        let result = judge(
            [drawn], downOn(drawn, 1000), moveOn(p[0], 1240), move(1490, 0.9, 0.2), moveOn(p[2], 1740), up(1800))
        #expect(grades(result) == [.perfect, .perfect, .miss, .perfect])
    }

    @Test func missingTheLineHeadMissesTheWholeLine() {
        let result = judge([drawn], down(1200, drawn.x, y(drawn.t)))
        #expect(grades(result) == [.miss, .miss, .miss, .miss])
        #expect(result.judgments.allSatisfy { $0.timeMs == 1150 })
    }

    @Test func latePressJudgesLinePointsThatAlreadyPassed() {
        let quick = line(1000, 0.30, (1100, 0.31), (1400, 0.40))
        let result = judge([quick], downOn(quick, 1120), moveOn(points(quick)[1], 1390), up(1450))
        #expect(grades(result) == [.good, .perfect, .perfect])
        #expect(result.judgments[1].timeMs == 1120)
    }

    private var beforeTurn: Note { line(1000, 0.30, (1500, 0.40), (2000, 0.50)) }

    private func afterTurn(_ head: Int64) -> Note { line(head, 0.50, (2500, 0.60), (3000, 0.70)) }

    private func followBoth(_ second: Note, _ extra: TouchEvent...) -> [TouchEvent] {
        let first = points(beforeTurn)
        let next = points(second)
        return [downOn(beforeTurn, 1000), moveOn(first[0], 1490), moveOn(first[1], 1990)] + extra
            + [moveOn(next[0], 2490), moveOn(next[1], 2990), up(3100)]
    }

    private func headOfSecond(_ result: JudgeResult) -> Judgment? {
        result.judgments.first { $0.noteIndex == 1 && $0.pointIndex == 0 }
    }

    @Test func secondHalfOfASplitLineStartsWithTheFingerAlreadyOnIt() {
        for head: Int64 in [2000, 2125] {
            let second = afterTurn(head)
            let result = Judge.judge([beforeTurn, second], sweep: sweep, events: followBoth(second))
            #expect(grades(result) == Array(repeating: .perfect, count: 6), "head \(head)")
            #expect(headOfSecond(result)?.offsetMs == 0)
        }
    }

    @Test func slidingOntoTheSecondHeadLateIsGradedByTime() {
        let second = afterTurn(2125)
        let result = Judge.judge(
            [beforeTurn, second], sweep: sweep,
            events: followBoth(second, move(2100, 0.9, 0.5), move(2200, second.x, y(second.t))))
        #expect(result.gradeOf(noteIndex: 1, pointIndex: 0) == .great)
        #expect(close(headOfSecond(result)!.offsetMs!, 75, 1e-9))
    }

    @Test func aFingerThatDidNotFollowTheFirstLineDoesNotStartTheSecond() {
        let second = afterTurn(2125)
        let result = judge([second], down(1800, second.x, y(second.t)), up(3100))
        #expect(grades(result) == [.miss, .miss, .miss])
    }

    @Test func chainingEndsAfterTheWindow() {
        let far = line(2600, 0.50, (2700, 0.55))
        let first = points(beforeTurn)
        let result = judge(
            [beforeTurn, far], downOn(beforeTurn, 1000), moveOn(first[0], 1490), moveOn(first[1], 1990),
            move(2590, far.x, y(far.t)), up(2800))
        #expect(result.judgments.filter { $0.noteIndex == 0 }.map(\.grade) == [.perfect, .perfect, .perfect])
        #expect(result.gradeOf(noteIndex: 1, pointIndex: 0) == .miss)
    }

    @Test func cancelVoidsTheLineInProgressAndItIsJudgedAgainAfterRewind() {
        let p = points(drawn)
        let session = session([drawn])
        session.onTouch(downOn(drawn, 1000))
        session.onTouch(moveOn(p[0], 1240))
        session.advanceTo(1300)
        #expect(session.judgments.count == 2)

        let cancelled = session.onTouch(TouchEvent(timeMs: 1300, pointerId: 0, action: .cancel, x: 0, y: 0))
        #expect(cancelled.count == 1)
        guard case .voided(let noteIndex, let voided)? = cancelled.first else {
            Issue.record("not voided")
            return
        }
        #expect(noteIndex == 0)
        #expect(voided.map(\.pointIndex) == [0, 1])
        #expect(session.judgments.isEmpty)
        #expect(session.state(0) == .pending)

        session.advanceTo(-700)
        session.onTouch(downOn(drawn, 1010))
        session.onTouch(moveOn(p[0], 1240))
        session.onTouch(moveOn(p[1], 1490))
        session.onTouch(moveOn(p[2], 1740))
        session.onTouch(up(1800))
        session.finish()
        #expect(session.judgments.map(\.grade) == [.perfect, .perfect, .perfect, .perfect])
    }

    @Test func cancelAllReleasesHoldsWithoutMiss() {
        let note = hold(1000, 0.5, 1000)
        let session = session([note])
        session.onTouch(downOn(note, 1000))
        #expect(session.cancelAll() == [.voided(noteIndex: 0, judgments: [])])
        #expect(session.state(0) == .pending)

        session.advanceTo(0)
        session.onTouch(downOn(note, 990))
        session.onTouch(up(2000))
        #expect(session.judgments.map(\.grade) == [.perfect])
    }

    @Test func finishSettlesEverything() {
        let notes = [tap(1000, 0.3), hold(1000, 0.7, 2000), tap(5000, 0.5)]
        let session = session(notes)
        session.onTouch(downOn(notes[1], 1000, id: 1))
        session.finish()
        #expect(session.isFinished)
        #expect(session.judgments.map(\.noteIndex) == [0, 1, 2])
        #expect(session.judgments.map(\.grade) == [.miss, .perfect, .miss])
    }

    @Test func everyUnitIsJudgedExactlyOnceAndTheResultIsRepeatable() {
        let shifted = line(3000, 0.30, (3250, 0.35), (3500, 0.40), (3750, 0.45))
        let notes = [tap(1000, 0.2), hold(1500, 0.5, 500), shifted]
        let events = [downOn(notes[0], 1010), up(1030), downOn(notes[1], 1490, id: 1), up(1800, id: 1)]
        let first = Judge.judge(notes, sweep: sweep, events: events)
        #expect(Judge.judge(notes, sweep: sweep, events: events) == first)
        #expect(first.judgments.count == first.unitCount)
        #expect(Set(first.judgments.map { [$0.noteIndex, $0.pointIndex] }).count == first.judgments.count)
        #expect(grades(first) == [.perfect, .miss, .miss, .miss, .miss, .miss])
    }

    @Test func configRejectsInconsistentWindows() async {
        await #expect(processExitsWith: .failure) { _ = JudgeConfig(perfectMs: 120, greatMs: 100) }
        await #expect(processExitsWith: .failure) { _ = JudgeConfig(goodMs: 90) }
        await #expect(processExitsWith: .failure) { _ = JudgeConfig(hitRadius: 0) }
    }
}
