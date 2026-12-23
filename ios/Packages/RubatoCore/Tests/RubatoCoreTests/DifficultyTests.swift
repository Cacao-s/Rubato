import Testing

@testable import RubatoCore

@Suite struct DifficultyTests {
    private func tap(_ t: Int64, _ x: Double = 0.5) -> Note { .tap(TapNote(t: t, x: x, source: .manual)) }

    private func steady(_ perSecond: Int, _ seconds: Int) -> [Note] {
        (0..<(perSecond * seconds)).map { tap((Double($0) * 1000.0 / Double(perSecond)).roundToLong()) }
    }

    private func difficulty(_ notes: [Note], _ seconds: Int = 60) -> Int {
        Difficulty.of(notes, rangeStartMs: 0, rangeEndMs: Int64(seconds) * 1000)
    }

    private func effective(_ notes: [Note], _ seconds: Int = 60) -> Double {
        Difficulty.effectiveDensity(notes, rangeStartMs: 0, rangeEndMs: Int64(seconds) * 1000)
    }

    @Test func anchorsFromTheResearch() {
        #expect(difficulty(steady(2, 60)) == 4)
        #expect(difficulty(steady(5, 60)) == 25)
        #expect(difficulty(steady(7, 60)) == 49)
        #expect(difficulty(steady(10, 60)) == 100)
    }

    @Test func staysWithinOneToHundred() {
        #expect(difficulty([]) == 1)
        #expect(difficulty([tap(1000)]) == 1)
        #expect(difficulty(steady(20, 60)) == 100)
    }

    @Test func sameDensityGivesTheSameDifficultyForShortAndLongRanges() {
        #expect(difficulty(steady(5, 30), 30) == difficulty(steady(5, 120), 120))
        let shortest = difficulty(steady(8, 10), 10)
        let longest = difficulty(steady(8, 300), 300)
        #expect(longest == 64)
        #expect(shortest >= longest - 3 && shortest <= longest, "10 s: \(shortest), 300 s: \(longest)")
    }

    @Test func aShortDenseBurstCountsMoreThanTheAverage() {
        let calm = steady(2, 60)
        let burst = calm + (0..<80).map { tap(30_000 + Int64($0) * 100 + 50, 0.2) }
        let spread = calm + (0..<80).map { tap(Int64($0) * 750 + 25, 0.2) }
        #expect(effective(burst) > effective(spread))
    }

    @Test func holdsLinesAndSimultaneousPressesWeighMore() {
        let times = (0..<120).map { Int64($0) * 500 }
        let taps = times.map { tap($0) }
        let holds = times.map { Note.hold(HoldNote(t: $0, x: 0.5, durationMs: 400, source: .manual)) }
        let lines = times.map {
            Note.line(
                LineNote(
                    t: $0, x: 0.5, points: [LinePoint(t: $0 + 100, x: 0.5), LinePoint(t: $0 + 200, x: 0.5)],
                    source: .manual))
        }
        let pairs = times.flatMap { [tap($0, 0.3), tap($0, 0.7)] }

        #expect(effective(holds) > effective(taps))
        #expect(effective(lines) > effective(holds))
        #expect(close(effective(taps) * 2.5, effective(pairs), 1e-9))
    }

    @Test func aHeldHoldMakesOtherNotesHeavier() {
        let taps = (0..<40).map { tap(10_000 + Int64($0) * 250, 0.7) }
        let holdAlone = [Note.hold(HoldNote(t: 9_000, x: 0.2, durationMs: 20_000, source: .manual))]
        let together = effective(holdAlone + taps)
        let separate = effective(holdAlone) + effective(taps)
        #expect(together > separate)
    }

    @Test func addingANoteNeverLowersAndRemovingNeverRaises() {
        var random = SeededRandom(20_261_221)
        for _ in 0..<300 {
            let notes = randomChart(&random)
            let base = effective(notes)
            let baseDifficulty = difficulty(notes)
            let added = notes + [randomNote(&random)]
            #expect(effective(added) >= base - 1e-9)
            #expect(difficulty(added) >= baseDifficulty)
            if !notes.isEmpty {
                var removed = notes
                removed.remove(at: Int.random(in: 0..<removed.count, using: &random))
                #expect(effective(removed) <= base + 1e-9)
                #expect(difficulty(removed) <= baseDifficulty)
            }
        }
    }

    @Test func deterministicAndIndependentOfInputOrder() {
        var random = SeededRandom(7)
        let notes = randomChart(&random)
        let first = effective(notes)
        #expect(first == effective(notes))
        var shuffle = SeededRandom(1)
        #expect(close(first, effective(notes.shuffled(using: &shuffle)), 1e-9))
        #expect(difficulty(notes) == difficulty(notes.reversed()))
    }

    @Test func parametersLiveInOnePlace() {
        let linear = DifficultyParams(p: 1.0)
        #expect(Difficulty.of(steady(10, 60), rangeStartMs: 0, rangeEndMs: 60_000, params: linear) == 10)
        #expect(Difficulty.of(steady(5, 60), rangeStartMs: 0, rangeEndMs: 60_000, params: DifficultyParams(c: 2.0)) == 50)
        #expect(Difficulty.formulaVersion == 1)
    }

    private func randomChart(_ random: inout SeededRandom) -> [Note] {
        let count = Int.random(in: 0..<200, using: &random)
        return (0..<count).map { _ in randomNote(&random) }
    }

    private func randomNote(_ random: inout SeededRandom) -> Note {
        let t = Int64.random(in: 0..<60_000, using: &random)
        let x = Double.random(in: 0..<1, using: &random)
        switch Int.random(in: 0..<3, using: &random) {
        case 0: return tap(t, x)
        case 1:
            return .hold(
                HoldNote(t: t, x: x, durationMs: Int64.random(in: 50..<4_000, using: &random), source: .manual))
        default:
            let count = Int.random(in: 1..<6, using: &random)
            return .line(
                LineNote(
                    t: t, x: x, points: (0..<count).map { LinePoint(t: t + 100 * Int64($0 + 1), x: x) },
                    source: .manual))
        }
    }
}
