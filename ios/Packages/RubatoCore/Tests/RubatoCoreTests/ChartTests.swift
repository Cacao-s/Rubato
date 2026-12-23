import Foundation
import Testing

@testable import RubatoCore

private let example = """
    {
      "v": 1,
      "geo": 1,
      "timing": {
        "bpm": 120.0,
        "variable": false,
        "beats": [28012, 28512, 29012, 29512, 30012, 30512, 31012, 31512, 32012, 32512, 33012],
        "bars": [1, 5, 9]
      },
      "sweep": { "periodMs": 2000, "originMs": 30512, "yTop": 0.18, "yBot": 0.82, "firstDir": "down" },
      "density": { "value": 1.0, "base": 312 },
      "analyzed": [ { "startMs": 30000, "endMs": 120000, "gen": "1.0.0", "cfg": 1 } ],
      "notes": [
        {"t":30512,"k":"tap","x":0.230,"s":"auto","i":0.912,"on":true},
        {"t":30512,"k":"tap","x":0.770,"s":"auto","i":0.880,"on":true},
        {"t":31012,"k":"hold","x":0.500,"d":1000,"s":"auto","i":0.640,"on":true},
        {"t":32012,"k":"line","x":0.300,"p":[[32137,0.330],[32262,0.360],[32387,0.390]],"s":"auto","i":0.700,"on":true},
        {"t":32762,"k":"tap","x":0.610,"s":"auto","i":0.210,"on":false},
        {"t":33012,"k":"tap","x":0.450,"s":"manual","on":true}
      ]
    }
    """

private let lastNote = #"{"t":33012,"k":"tap","x":0.450,"s":"manual","on":true}"#

private func replaced(_ target: String, _ replacement: String, in text: String = example) -> String {
    precondition(text.contains(target), "missing \(target)")
    return text.replacingOccurrences(of: target, with: replacement)
}

private func manualTap(_ t: Int64, _ x: Double = 0.5) -> Note { .tap(TapNote(t: t, x: x, source: .manual)) }

private func baseChart(_ notes: [Note]) -> Chart {
    Chart(
        geometryVersion: 1,
        timing: Timing(bpm: 120, variable: false, beats: [0, 500, 1000], bars: [0]),
        sweep: Sweep(periodMs: 2000, originMs: 0, yTop: Geometry.yTop, yBot: Geometry.yBot, firstDir: .down),
        density: Density(value: 1.0, base: notes.count),
        analyzed: [AnalyzedSpan(startMs: 0, endMs: 10_000, gen: "1.0.0", cfg: 1)],
        notes: notes
    )
}

@Suite struct ChartJsonTests {
    @Test func decodesDataModelExample() throws {
        let chart = try ChartJson.decode(example)

        #expect(chart.geometryVersion == 1)
        #expect(
            chart.timing
                == Timing(
                    bpm: 120, variable: false,
                    beats: [28012, 28512, 29012, 29512, 30012, 30512, 31012, 31512, 32012, 32512, 33012],
                    bars: [1, 5, 9]))
        #expect(chart.sweep == Sweep(periodMs: 2000, originMs: 30512, yTop: 0.18, yBot: 0.82, firstDir: .down))
        #expect(chart.density == Density(value: 1.0, base: 312))
        #expect(chart.analyzed == [AnalyzedSpan(startMs: 30000, endMs: 120000, gen: "1.0.0", cfg: 1)])
        #expect(
            chart.notes == [
                .tap(TapNote(t: 30512, x: 0.23, source: .auto, importance: 0.912)),
                .tap(TapNote(t: 30512, x: 0.77, source: .auto, importance: 0.88)),
                .hold(HoldNote(t: 31012, x: 0.5, durationMs: 1000, source: .auto, importance: 0.64)),
                .line(
                    LineNote(
                        t: 32012, x: 0.3,
                        points: [
                            LinePoint(t: 32137, x: 0.33), LinePoint(t: 32262, x: 0.36), LinePoint(t: 32387, x: 0.39),
                        ], source: .auto, importance: 0.7)),
                .tap(TapNote(t: 32762, x: 0.61, source: .auto, importance: 0.21, enabled: false)),
                .tap(TapNote(t: 33012, x: 0.45, source: .manual)),
            ])
    }

    @Test func roundTripKeepsTheChart() throws {
        let chart = try ChartJson.decode(example)
        #expect(try ChartJson.decode(ChartJson.encode(chart)) == chart)
    }

    @Test func androidDemoChartRoundTripsByteForByte() throws {
        var root = URL(fileURLWithPath: #filePath)
        for _ in 0..<6 { root.deleteLastPathComponent() }
        let url = root.appendingPathComponent("android/app/src/main/assets/demo/demo-chart.json")
        let text = try String(contentsOf: url, encoding: .utf8)
        let chart = try ChartJson.decode(text)
        let encoded = ChartJson.encode(chart)
        #expect(try ChartJson.decode(encoded) == chart)
        #expect(encoded == text.trimmingCharacters(in: .whitespacesAndNewlines))
        #expect(ChartStats.counts(chart.notes.filter(\.enabled)) == NoteCounts(tap: 371, hold: 24, line: 10))
    }

    @Test func encodesShortFieldNamesAndOmitsAbsentOnes() throws {
        let text = ChartJson.encode(try ChartJson.decode(example))

        #expect(text.hasPrefix(#"{"v":1,"geo":1,"timing":{"bpm":120.0,"variable":false,"#))
        #expect(
            text.contains(#""sweep":{"periodMs":2000,"originMs":30512,"yTop":0.18,"yBot":0.82,"firstDir":"down"}"#))
        #expect(text.contains(#"{"t":33012,"k":"tap","x":0.45,"s":"manual","on":true}"#))
        #expect(text.contains(#"{"t":31012,"k":"hold","x":0.5,"d":1000,"s":"auto","i":0.64,"on":true}"#))
        #expect(text.contains(#""p":[[32137,0.33],[32262,0.36],[32387,0.39]]"#))
    }

    @Test func roundsRatiosToThreeDecimalsAndBpmToOne() throws {
        var chart = baseChart([
            .tap(TapNote(t: 1000, x: 0.12345, source: .auto, importance: 0.98765)),
            .line(LineNote(t: 2000, x: 0.35, points: [LinePoint(t: 2100, x: 0.33333)], source: .manual)),
        ])
        chart.timing = Timing(bpm: 127.46, variable: false, beats: [1000], bars: [])
        chart.sweep = Sweep(periodMs: 2000, originMs: 0, yTop: 0.18049, yBot: 0.81951, firstDir: .up)
        chart.density = Density(value: 1.26, base: 10)

        let decoded = try ChartJson.decode(ChartJson.encode(chart))

        #expect(decoded.timing.bpm == 127.5)
        #expect(decoded.sweep.yTop == 0.18)
        #expect(decoded.sweep.yBot == 0.82)
        #expect(decoded.density.value == 1.3)
        #expect(decoded.notes[0].x == 0.123)
        #expect(decoded.notes[0].importance == 0.988)
        guard case .line(let line) = decoded.notes[1] else {
            Issue.record("not a line")
            return
        }
        #expect(line.points[0].x == 0.333)
    }

    @Test func ignoresUnknownFields() throws {
        let text = replaced(
            #"{"t":33012,"#, #"{"z":9,"t":33012,"#,
            in: replaced(#""geo": 1,"#, #""geo": 1, "future": {"a": 1},"#))
        #expect(try ChartJson.decode(text) == ChartJson.decode(example))
    }

    @Test func sortsNotesByTimeThenX() throws {
        let text = replaced(
            #""notes":[]"#,
            #""notes":[{"t":3000,"k":"tap","x":0.2,"s":"manual","on":true},{"t":2000,"k":"tap","x":0.9,"s":"manual","on":true},{"t":2000,"k":"tap","x":0.1,"s":"manual","on":true}]"#,
            in: ChartJson.encode(baseChart([])))
        let notes = try ChartJson.decode(text).notes
        #expect(notes.map(\.t) == [2000, 2000, 3000])
        #expect(notes.map(\.x) == [0.1, 0.9, 0.2])
    }

    @Test func rejectsNewerVersions() {
        let newerV = #expect(throws: ChartTooNewException.self) {
            try ChartJson.decode(replaced(#""v": 1"#, #""v": 2"#))
        }
        #expect(newerV?.field == "v")
        #expect(newerV?.found == 2)
        #expect(newerV?.supported == 1)

        let newerGeo = #expect(throws: ChartTooNewException.self) {
            try ChartJson.decode(replaced(#""geo": 1"#, #""geo": 2"#))
        }
        #expect(newerGeo?.field == "geo")
    }

    @Test func rejectsBrokenDocuments() {
        let broken = [
            "not json",
            "[1, 2]",
            replaced(#""v": 1,"#, ""),
            replaced(#""v": 1"#, #""v": 0"#),
            replaced(#""v": 1"#, #""v": "1""#),
            replaced(#""firstDir": "down""#, #""firstDir": "left""#),
            replaced(#""periodMs": 2000"#, #""periodMs": 0"#),
            replaced(#""yTop": 0.18"#, #""yTop": 0.9"#),
            replaced(#""value": 1.0"#, #""value": 2.5"#),
            replaced(#""bars": [1, 5, 9]"#, #""bars": [1, 5, 11]"#),
            replaced("28512, 29012", "29012, 28512"),
            replaced(#""endMs": 120000"#, #""endMs": 30000"#),
        ]
        for text in broken {
            #expect(throws: ChartFormatException.self, "\(text)") { try ChartJson.decode(text) }
        }
    }

    @Test func rejectsBrokenNotes() {
        let broken: [(String, String)] = [
            ("unknown kind", #"{"t":40000,"k":"flick","x":0.5,"s":"manual","on":true}"#),
            ("unknown source", #"{"t":40000,"k":"tap","x":0.5,"s":"ai","on":true}"#),
            ("hold without d", #"{"t":40000,"k":"hold","x":0.5,"s":"manual","on":true}"#),
            ("hold d = 0", #"{"t":40000,"k":"hold","x":0.5,"d":0,"s":"manual","on":true}"#),
            ("line without p", #"{"t":40000,"k":"line","x":0.5,"s":"manual","on":true}"#),
            ("line with empty p", #"{"t":40000,"k":"line","x":0.5,"p":[],"s":"manual","on":true}"#),
            ("line p not after t", #"{"t":40000,"k":"line","x":0.5,"p":[[40000,0.4]],"s":"manual","on":true}"#),
            (
                "line p not increasing",
                #"{"t":40000,"k":"line","x":0.5,"p":[[40200,0.4],[40100,0.3]],"s":"manual","on":true}"#
            ),
            ("line p x out of range", #"{"t":40000,"k":"line","x":0.5,"p":[[40200,1.4]],"s":"manual","on":true}"#),
            ("line p fractional time", #"{"t":40000,"k":"line","x":0.5,"p":[[40200.5,0.4]],"s":"manual","on":true}"#),
            ("line p not a pair", #"{"t":40000,"k":"line","x":0.5,"p":[[40200]],"s":"manual","on":true}"#),
            ("auto without i", #"{"t":40000,"k":"tap","x":0.5,"s":"auto","on":true}"#),
            ("i out of range", #"{"t":40000,"k":"tap","x":0.5,"s":"auto","i":1.5,"on":true}"#),
            ("manual off", #"{"t":40000,"k":"tap","x":0.5,"s":"manual","on":false}"#),
            ("x out of range", #"{"t":40000,"k":"tap","x":1.2,"s":"manual","on":true}"#),
            ("negative t", #"{"t":-1,"k":"tap","x":0.5,"s":"manual","on":true}"#),
            ("outside analyzed", #"{"t":130000,"k":"tap","x":0.5,"s":"manual","on":true}"#),
            ("missing on", #"{"t":40000,"k":"tap","x":0.5,"s":"manual"}"#),
        ]
        for (name, note) in broken {
            let text = replaced(lastNote, note)
            #expect(throws: ChartFormatException.self, "\(name)") { try ChartJson.decode(text) }
        }
    }

    @Test func limitsTheNumberOfNotes() throws {
        func chartWith(_ count: Int) -> Chart {
            var chart = baseChart((0..<count).map { manualTap(1000 + Int64($0)) })
            chart.analyzed = [AnalyzedSpan(startMs: 0, endMs: 100_000, gen: "1.0.0", cfg: 1)]
            return chart
        }
        _ = try ChartJson.decode(ChartJson.encode(chartWith(ChartValidator.maxNotes)))
        #expect(throws: ChartFormatException.self) {
            try ChartJson.decode(ChartJson.encode(chartWith(ChartValidator.maxNotes + 1)))
        }
    }

    @Test func oldVersionsAreUpgradedBeforeDecoding() throws {
        let renameSweep = ChartMigrations(
            currentVersion: 2,
            steps: [
                1: { old in
                    var next = old
                    next["sweep"] = old["judgeLine"]
                    next["judgeLine"] = nil
                    return next
                }
            ])
        let v1 = replaced(#""sweep":"#, #""judgeLine":"#)

        #expect(throws: ChartFormatException.self) { try ChartJson.decode(v1) }
        #expect(try ChartJson.decode(v1, migrations: renameSweep) == ChartJson.decode(example))
    }

    @Test func migrationsRunInOrderAndRewriteV() throws {
        let steps = ChartMigrations(
            currentVersion: 3,
            steps: [
                1: { old in
                    var next = old
                    next["trail"] = .string("1")
                    return next
                },
                2: { old in
                    var next = old
                    if case .string(let trail)? = old["trail"] { next["trail"] = .string(trail + "2") }
                    return next
                },
            ])

        let upgraded = try steps.upgrade(JSONObject([("v", .int(1))]))
        #expect(upgraded["v"] == .int(3))
        #expect(upgraded["trail"] == .string("12"))

        let current = JSONObject([("v", .int(3))])
        #expect(try steps.upgrade(current) == current)
        #expect(throws: ChartTooNewException.self) { try steps.upgrade(JSONObject([("v", .int(4))])) }
    }

    @Test func migrationsWithAGapAreRejected() async {
        await #expect(processExitsWith: .failure) {
            _ = ChartMigrations(currentVersion: 3, steps: [1: { $0 }])
        }
    }

    @Test func rangeChecks() throws {
        let chart = try ChartJson.decode(example)
        func problems(_ chart: Chart, _ start: Int64, _ end: Int64) -> [String] {
            ChartValidator.rangeProblems(chart, rangeStartMs: start, rangeEndMs: end)
        }

        #expect(problems(chart, 30000, 120000) == [])
        #expect(!problems(chart, 20000, 40000).isEmpty)
        #expect(!problems(chart, 40000, 50000).isEmpty)
        #expect(!problems(chart, 40000, 40000).isEmpty)

        var crowded = chart
        crowded.notes = (0..<11).map { manualTap(40000, 0.05 + Double($0) * 0.09) }
        #expect(problems(crowded, 30000, 120000).contains { $0.contains("simultaneous") })
        crowded.notes = Array(crowded.notes.prefix(10))
        #expect(problems(crowded, 30000, 120000) == [])
    }

    @Test func rangeMayCrossAdjacentAnalyzedSpans() throws {
        var chart = try ChartJson.decode(example)
        chart.analyzed = [
            AnalyzedSpan(startMs: 30000, endMs: 60000, gen: "1.0.0", cfg: 1),
            AnalyzedSpan(startMs: 60000, endMs: 120000, gen: "1.1.0", cfg: 1),
        ]
        #expect(ChartValidator.rangeProblems(chart, rangeStartMs: 30000, rangeEndMs: 90000) == [])
    }

    @Test func playableNotesAreEnabledAndInsideTheRange() throws {
        let chart = try ChartJson.decode(example)
        func playable(_ start: Int64, _ end: Int64) -> [Note] {
            chart.playableNotes(rangeStartMs: start, rangeEndMs: end)
        }
        #expect(playable(30000, 120000).map(\.t) == [30512, 30512, 31012, 32012, 33012])
        #expect(playable(30512, 32012).map(\.t) == [30512, 30512, 31012])
        #expect(playable(30000, 120000).unitCount() == 8)
    }
}

@Suite struct ChartStatsTests {
    private func max(_ notes: [Note]) -> Int { ChartStats.maxSimultaneous(notes) }

    @Test func emptyAndSingle() {
        #expect(max([]) == 0)
        #expect(max([manualTap(1000)]) == 1)
    }

    @Test func pressesWithin30MsOfTheGroupStartAreOneGroup() {
        #expect(max([manualTap(1000, 0.2), manualTap(1000, 0.8)]) == 2)
        #expect(max([manualTap(1000), manualTap(1030)]) == 2)
        #expect(max([manualTap(1000), manualTap(1031)]) == 1)
        #expect(max([manualTap(0), manualTap(20), manualTap(45)]) == 2)
    }

    @Test func heldHoldsCount() {
        let hold = Note.hold(HoldNote(t: 0, x: 0.2, durationMs: 1000, source: .manual))
        #expect(max([hold, manualTap(500)]) == 2)
        #expect(max([hold, manualTap(1000)]) == 2)
        #expect(max([hold, manualTap(1001)]) == 1)
    }

    @Test func linesInProgressCount() {
        let line = Note.line(
            LineNote(t: 0, x: 0.2, points: [LinePoint(t: 300, x: 0.3), LinePoint(t: 600, x: 0.4)], source: .manual))
        #expect(max([line, manualTap(600)]) == 2)
        #expect(max([line, manualTap(601)]) == 1)
    }

    @Test func holdsAndPressesAddUp() {
        let notes: [Note] = [
            .hold(HoldNote(t: 0, x: 0.1, durationMs: 2000, source: .manual)),
            .hold(HoldNote(t: 100, x: 0.3, durationMs: 2000, source: .manual)),
            manualTap(1000, 0.5),
            manualTap(1010, 0.7),
            manualTap(1020, 0.9),
        ]
        #expect(max(notes) == 5)
    }

    @Test func countsEachKind() {
        let notes: [Note] = [
            manualTap(0),
            manualTap(10),
            .hold(HoldNote(t: 20, x: 0.5, durationMs: 100, source: .manual)),
            .line(
                LineNote(t: 30, x: 0.5, points: [LinePoint(t: 40, x: 0.5), LinePoint(t: 50, x: 0.5)], source: .manual)),
        ]
        #expect(ChartStats.counts(notes) == NoteCounts(tap: 2, hold: 1, line: 1))
        #expect(notes.unitCount() == 6)
    }
}

@Suite struct ChartValidatorLineTests {
    private func chart(_ notes: Note...) -> Chart {
        Chart(
            geometryVersion: 1,
            timing: Timing(bpm: 120, variable: false, beats: [0, 500, 1_000, 1_500, 2_000, 2_500, 3_000], bars: [0, 4]),
            sweep: Sweep(periodMs: 2_000, originMs: 0, yTop: Geometry.yTop, yBot: Geometry.yBot, firstDir: .down),
            density: Density(value: 1.0, base: 1),
            analyzed: [AnalyzedSpan(startMs: 0, endMs: 10_000, gen: "t", cfg: 1)],
            notes: notes
        )
    }

    private func line(_ t: Int64, _ x: Double, _ points: (Int64, Double)...) -> Note {
        .line(LineNote(t: t, x: x, points: points.map { LinePoint(t: $0.0, x: $0.1) }, source: .manual))
    }

    @Test func slantedAndVerticalLinesPass() {
        let c = chart(line(500, 0.4, (700, 0.45), (900, 0.5)), line(3_000, 0.5, (3_200, 0.5)))
        #expect(ChartValidator.problems(c) == [])
    }

    @Test func flatLineIsRejected() {
        let problems = ChartValidator.problems(chart(line(500, 0.2, (700, 0.6))))
        #expect(problems.count == 1)
        #expect(problems.first?.hasPrefix("notes[0]: line segment 0 is flatter than") == true)
    }

    @Test func requireValidThrowsOnFlatLine() {
        #expect(throws: ChartFormatException.self) {
            try ChartValidator.requireValid(chart(line(500, 0.2, (700, 0.6))))
        }
    }
}
