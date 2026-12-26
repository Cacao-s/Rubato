import Foundation
import RubatoCore
import RubatoGenerator
import Testing

@testable import RubatoEditing

private let rangeStart: Int64 = 0
private let rangeEnd: Int64 = 34_000

private func demoChart() -> Chart {
    var notes: [Note] = []
    func tap(_ t: Int64, _ x: Double) { notes.append(.tap(TapNote(t: t, x: x, importance: 0.5))) }
    func hold(_ t: Int64, _ x: Double, _ d: Int64) {
        notes.append(.hold(HoldNote(t: t, x: x, durationMs: d, importance: 0.5)))
    }
    func line(_ t0: Int64, _ x0: Double, _ t1: Int64, _ x1: Double, _ count: Int) {
        let points = (1...count).map { i -> LinePoint in
            let f = Double(i) / Double(count)
            return LinePoint(t: t0 + Int64(Double(t1 - t0) * f), x: x0 + (x1 - x0) * f)
        }
        notes.append(.line(LineNote(t: t0, x: x0, points: points, importance: 0.5)))
    }

    for i in 0..<12 { tap(2_000 + Int64(i) * 500, i % 2 == 0 ? 0.3 : 0.7) }
    tap(8_000, 0.25)
    tap(8_000, 0.75)
    hold(9_000, 0.3, 1_500)
    tap(9_500, 0.7)
    tap(10_000, 0.7)
    tap(11_000, 0.5)
    line(12_000, 0.30, 13_500, 0.60, 6)
    line(14_000, 0.72, 15_500, 0.45, 6)
    line(16_750, 0.40, 17_950, 0.66, 5)
    line(18_000, 0.66, 18_750, 0.80, 3)
    hold(20_000, 0.5, 3_000)
    tap(21_000, 0.2)
    tap(22_000, 0.8)
    for i in 0..<8 {
        let t = 24_000 + Int64(i) * 1_000
        if i % 4 == 0 {
            tap(t, 0.3)
            tap(t, 0.7)
        } else {
            tap(t, i % 2 == 0 ? 0.4 : 0.6)
        }
        if i % 4 == 2 { hold(t + 500, i % 2 == 0 ? 0.75 : 0.25, 400) }
    }
    let sorted = notes.stableSorted { $0.t }
    let beats = (0..<(rangeEnd / 500)).map { $0 * 500 }
    return Chart(
        geometryVersion: Geometry.version,
        timing: Timing(bpm: 120, variable: false, beats: beats, bars: beats.indices.filter { $0 % 4 == 0 }),
        sweep: JudgeLine.sweepFor(bpm: 120, beatsPerPass: JudgeLine.chooseBeatsPerPass(bpm: 120), originMs: 0),
        density: Density(value: 1.0, base: sorted.count),
        analyzed: [AnalyzedSpan(startMs: rangeStart, endMs: rangeEnd, gen: "demo", cfg: 1)],
        notes: sorted)
}

@Suite struct LevelFileTests {
    private let chart = demoChart()

    private func level(
        _ song: LevelSong = LevelSong(title: "Song A", artist: "Artist A", fileName: nil, durationMs: 252_000)
    ) -> LevelFile {
        LevelFile(
            appVersion: "1.0.0", exportedAt: 1_766_313_000_000, song: song, rangeStartMs: rangeStart,
            rangeEndMs: rangeEnd, chart: chart)
    }

    private func problemOf(_ text: String) -> LevelFileProblem? {
        do {
            _ = try LevelFileCodec.decode(text)
            Issue.record("decoded: \(text.prefix(200))")
            return nil
        } catch let error as LevelFileException {
            return error.problem
        } catch {
            Issue.record("unexpected \(error)")
            return nil
        }
    }

    private func edited(_ change: (inout JSONObject) -> Void) throws -> String {
        var root = try #require(try JSONValue.parse(try LevelFileCodec.encode(level())).objectValue)
        change(&root)
        return JSONValue.object(root).encoded()
    }

    private func object(_ pairs: (String, JSONValue)...) -> JSONValue { .object(JSONObject(pairs)) }

    private func problem(_ key: String, _ value: JSONValue?) throws -> LevelFileProblem? {
        problemOf(try edited { $0[key] = value })
    }

    @Test func roundTripKeepsSongRangeAndChart() throws {
        let decoded = try LevelFileCodec.decode(Data(try LevelFileCodec.encode(level()).utf8))
        #expect(decoded.song == level().song)
        #expect(decoded.rangeStartMs == rangeStart)
        #expect(decoded.rangeEndMs == rangeEnd)
        #expect(ChartJson.encode(decoded.chart) == ChartJson.encode(chart))
        #expect(decoded.appVersion == "1.0.0")
        let withBom = try LevelFileCodec.decode(Data(("\u{FEFF}" + (try LevelFileCodec.encode(level()))).utf8))
        #expect(withBom.song == level().song)
    }

    @Test func keyOrderAndNullsMatchAndroid() throws {
        let text = try LevelFileCodec.encode(level())
        #expect(
            text.hasPrefix(
                #"{"kind":"rubato.level","format":1,"appVersion":"1.0.0","exportedAt":1766313000000,"song":{"title":"Song A","artist":"Artist A","fileName":null,"durationMs":252000},"range":{"startMs":0,"endMs":34000},"chart":{"v":1,"#
            ))
    }

    @Test func fileNameOnlyWhenTitleIsMissing() throws {
        let withTitle = try LevelFileCodec.decode(
            try LevelFileCodec.encode(
                level(LevelSong(title: "T", artist: nil, fileName: "a.mp3", durationMs: 100_000))))
        #expect(withTitle.song.fileName == nil)
        let without = try LevelFileCodec.decode(
            try LevelFileCodec.encode(
                level(LevelSong(title: nil, artist: nil, fileName: "a.mp3", durationMs: 100_000))))
        #expect(without.song.fileName == "a.mp3")
        #expect(without.song.title == nil)
    }

    @Test func doesNotCarryDifficultyBestRecordOrSongLocation() throws {
        let text = try LevelFileCodec.encode(level())
        #expect(!text.contains("difficulty"))
        #expect(!text.contains("best"))
        #expect(!text.contains("content://"))
    }

    @Test func notLevelFiles() throws {
        #expect(problemOf("hello") == .notLevel)
        #expect(problemOf("[]") == .notLevel)
        #expect(problemOf("{}") == .notLevel)
        #expect(problemOf(String(repeating: "[", count: 100_000)) == .notLevel)
        #expect(try problem("kind", .string("rubato.backup")) == .notLevel)
        #expect(try problem("chart", nil) == .notLevel)
        #expect(try problem("format", .string("1")) == .notLevel)
        #expect(try problem("format", .int(0)) == .notLevel)
    }

    @Test func tooLargeFileIsRejectedBeforeParsing() {
        let big = Data(repeating: UInt8(ascii: " "), count: LevelFileCodec.maxBytes + 1)
        let error = #expect(throws: LevelFileException.self) { try LevelFileCodec.decode(big) }
        #expect(error?.problem == .notLevel)
    }

    @Test func newerFormatOrChartIsTooNew() throws {
        #expect(try problem("format", .int(2)) == .tooNew)
        let newerChart = try edited {
            var chartObject = $0["chart"]!.objectValue!
            chartObject["v"] = .int(ChartJson.currentVersion + 1)
            $0["chart"] = .object(chartObject)
        }
        #expect(problemOf(newerChart) == .tooNew)
    }

    @Test func badSongOrRange() throws {
        #expect(try problem("song", object(("title", .string("x")), ("durationMs", .int(0)))) == .notLevel)
        let long = String(repeating: "x", count: 501)
        #expect(try problem("song", object(("title", .string(long)), ("durationMs", .int(1000)))) == .notLevel)
        for (start, end) in [(5000, 5000), (0, 3000), (0, 400_000)] {
            #expect(try problem("range", object(("startMs", .int(start)), ("endMs", .int(end)))) == .notLevel)
        }
    }

    @Test func rangeWithoutAnyNoteIsRejected() throws {
        let range = object(("startMs", .int(1_000_000)), ("endMs", .int(1_030_000)))
        #expect(try problem("range", range) == .notLevel)
    }

    @Test func absurdTimesAreRejectedInsteadOfOverflowing() throws {
        var hostile = chart
        hostile.notes = [.hold(HoldNote(t: 2_000, x: 0.5, durationMs: Int64.max, source: .manual))]
        var file = level()
        file.chart = hostile
        #expect(problemOf(try LevelFileCodec.encode(file)) == .notLevel)
        file.chart = chart
        file.chart.sweep.originMs = Int64.min
        #expect(problemOf(try LevelFileCodec.encode(file)) == .notLevel)
    }

    @Test func defaultFileNameReplacesIllegalCharacters() {
        #expect(LevelFileCodec.defaultFileName("Song A") == "Song A.rubato")
        #expect(LevelFileCodec.defaultFileName("a/b:c*d?e") == "a_b_c_d_e.rubato")
        #expect(LevelFileCodec.defaultFileName("").hasSuffix(".rubato"))
    }

    @Test func theSoundOfTheSongTravelsAlong() throws {
        let print = SongPrint(startMs: 4_000, levels: (0..<6_000).map { UInt8($0 % 251) })
        let song = LevelSong(title: "T", artist: nil, fileName: nil, durationMs: 100_000, print: print)
        #expect(try LevelFileCodec.decode(try LevelFileCodec.encode(level(song))).song.print == print)
    }

    @Test(arguments: [JSONValue.string("v9;0;AAAA"), .string(""), .int(3), .null])
    func aPrintThatCannotBeReadIsIgnored(_ value: JSONValue) throws {
        let text = try edited { root in
            guard var song = root["song"]?.objectValue else { return }
            song["print"] = value
            root["song"] = .object(song)
        }
        let decoded = try LevelFileCodec.decode(text)
        #expect(decoded.song.print == nil && decoded.song.title == "Song A")
    }
}
