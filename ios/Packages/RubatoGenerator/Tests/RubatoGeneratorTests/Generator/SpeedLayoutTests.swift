import Foundation
import RubatoCore
import Testing

@testable import RubatoGenerator

@Suite(.timeLimit(.minutes(5)))
struct SpeedLayoutTests {
    private static let start: Int64 = 2_000
    private static let end: Int64 = 62_000
    private static let songEnd: Int64 = 65_000
    private static let sweep = Sweep(periodMs: 2_000, originMs: 0, yTop: Geometry.yTop, yBot: Geometry.yBot, firstDir: .down)

    private static let busy = Result {
        let random = KotlinRandom(7)
        var midi = 64
        let melody = Fixtures.beats(start, end - 1, by: 375).map { t in
            midi = min(max(midi + random.nextInt(-4, 5), 55), 74)
            return Fixtures.note(t, t % 1_500 == 500 ? 1_100 : 300, midi)
        }
        let input = AnalysisInput(
            onsets: Fixtures.onsetsFor(melody) + Fixtures.drums(0, songEnd), beats: Fixtures.grid(bpm: 160, untilMs: songEnd),
            pitchNotes: melody, voiceSegments: [Fixtures.vocal(0, songEnd)])
        return try ChartGenerator.generate(input, rangeStartMs: start, rangeEndMs: end).chart
    }

    private func clashes(_ chart: Chart) -> Int {
        let rules = NotePlacement(chart.sweep)
        let shapes = chart.notes.map { rules.shapeOf($0) }
        var count = 0
        for i in shapes.indices {
            for j in shapes.indices where j < i && rules.conflict(shapes[i], shapes[j]) != nil { count += 1 }
        }
        return count
    }

    @Test func theOwnSpeedOfTheLevelChangesNothing() throws {
        let chart = try Self.busy.get()
        #expect(SpeedLayout.apply(chart, speed: .normal, rangeStartMs: Self.start, rangeEndMs: Self.end) == chart)
    }

    @Test(arguments: [PlaySpeed.fast, .double])
    func fasterLinesKeepTheRhythmAndLeaveEveryNoteInSight(_ speed: PlaySpeed) throws {
        let chart = try Self.busy.get()
        let played = SpeedLayout.apply(chart, speed: speed, rangeStartMs: Self.start, rangeEndMs: Self.end)
        let notes = chart.playableNotes(rangeStartMs: Self.start, rangeEndMs: Self.end).sortedInNoteOrder()
        #expect(played.sweep.speed == speed)
        #expect(played.notes.map(\.t) == notes.map(\.t))
        #expect(played.notes.map(\.kind) == notes.map(\.kind))
        #expect(played.notes.map(\.endMs) == notes.map(\.endMs))
        let rules = NotePlacement(played.sweep)
        #expect(played.notes.allSatisfy(rules.inBounds))
        var unmoved = chart
        unmoved.sweep.speed = speed
        unmoved.notes = notes
        #expect(clashes(unmoved) > 0)
        #expect(clashes(played) == 0)
        let moved = zip(notes, played.notes).filter { $0.x != $1.x }.count
        #expect(Double(moved) < 0.3 * Double(notes.count), "\(moved) of \(notes.count)")
        #expect(SpeedLayout.apply(chart, speed: speed, rangeStartMs: Self.start, rangeEndMs: Self.end) == played)
    }

    @Test func aLineFollowsTheJudgementLineAroundItsTurn() throws {
        let line = LineNote(t: 1_000, x: 0.3, points: [LinePoint(t: 1_900, x: 0.6)])
        #expect(line.legs(Self.sweep).map(\.count) == [2])
        var fast = Self.sweep
        fast.speed = .fast
        let leg = try #require(line.legs(fast).first)
        #expect(leg.count == 3)
        #expect(leg[1].y == Geometry.yBot)
        let turn = 1_000.0 * 4 / 3
        #expect(abs(leg[1].x - (0.3 + 0.3 * (turn - 1_000) / 900)) < 1e-9)
        #expect(leg[2].y < Geometry.yBot)
    }

    @Test func oneAndAHalfTimesStaysOnTheBeatForever() {
        var fast = Self.sweep
        fast.speed = .fast
        #expect(fast.passStartMs(300) == Self.sweep.passStartMs(200))
        #expect(abs(fast.yAt(Int64(400_000)) - Self.sweep.yAt(Int64(400_000))) < 1e-9)
    }
}
