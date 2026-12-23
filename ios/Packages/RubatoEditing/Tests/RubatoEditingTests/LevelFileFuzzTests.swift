import Foundation
import RubatoCore
import Testing

@testable import RubatoEditing

private struct Generator: RandomNumberGenerator {
    var state: UInt64

    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }
}

private enum Step {
    case key(String)
    case index(Int)
}

private typealias Path = [Step]

private func pattern(_ path: Path) -> String {
    path.map { step in
        switch step {
        case .key(let key): key
        case .index: "*"
        }
    }.joined(separator: ".")
}

private func allPaths(_ value: JSONValue, _ path: Path = []) -> [(Path, JSONValue)] {
    var out: [(Path, JSONValue)] = [(path, value)]
    switch value {
    case .object(let object):
        for entry in object.entries { out += allPaths(entry.value, path + [.key(entry.key)]) }
    case .array(let items):
        for (i, item) in items.enumerated() { out += allPaths(item, path + [.index(i)]) }
    default: break
    }
    return out
}

private func replacing(_ value: JSONValue, _ path: ArraySlice<Step>, _ change: (JSONValue) -> JSONValue?) -> JSONValue? {
    guard let step = path.first else { return change(value) }
    switch (step, value) {
    case (.key(let key), .object(var object)):
        guard let child = object[key] else { return value }
        object[key] = replacing(child, path.dropFirst(), change)
        return .object(object)
    case (.index(let i), .array(var items)):
        guard i < items.count else { return value }
        if let next = replacing(items[i], path.dropFirst(), change) { items[i] = next } else { items.remove(at: i) }
        return .array(items)
    default:
        return value
    }
}

private let extremes: [JSONValue] =
    [
        "0", "1", "-1", "2", "0.5", "1.5", "-0.0", "1e-300", "1e300", "-1e300", "1e999", "2147483647", "-2147483648",
        "4294967296", "9223372036854775807", "-9223372036854775808", "9223372036854775808", "1000000000000",
        "-1000000000000", "1000000000", "-1000000000", "999999999", "0.49999999999999994",
        String(repeating: "9", count: 400), "0." + String(repeating: "0", count: 400) + "1",
    ].map(JSONValue.number) + [.string("9223372036854775807"), .string("NaN"), .string("Infinity"), .string("-1")]

private let wrongTypes: [JSONValue] = [
    .null, .bool(true), .bool(false), .string(""), .string("x"), .array([]), .object(JSONObject()), .number("7"),
    .array([.number("1"), .number("2")]),
]

private func demoLevel(thinned: Bool) throws -> LevelFile {
    var root = URL(fileURLWithPath: #filePath)
    for _ in 0..<6 { root.deleteLastPathComponent() }
    let url = root.appendingPathComponent("android/app/src/main/assets/demo/demo-chart.json")
    var chart = try ChartJson.decode(String(contentsOf: url, encoding: .utf8))
    if thinned {
        let long = chart.notes.filter { $0.kind != .tap }.enumerated().filter { $0.offset % 4 == 0 }.map(\.element)
        let taps = chart.notes.enumerated().filter { $0.offset % 20 == 0 && $0.element.kind == .tap }.map(\.element)
        chart.notes = (taps + long).stableSorted { $0.t }
    }
    return LevelFile(
        appVersion: "1.0.0", exportedAt: 1_766_313_000_000,
        song: LevelSong(title: "Demo", artist: nil, fileName: nil, durationMs: 127_600),
        rangeStartMs: 0, rangeEndMs: min(127_600, chart.analyzed.last!.endMs), chart: chart)
}

private func exercise(_ file: LevelFile, density: Int) throws {
    let chart = file.chart
    let sweep = chart.sweep
    let start = file.rangeStartMs
    let end = file.rangeEndMs
    let playable = chart.playableNotes(rangeStartMs: start, rangeEndMs: end)

    _ = ChartStats.counts(chart.notes)
    _ = ChartStats.maxSimultaneous(chart.notes)
    _ = Difficulty.of(playable, rangeStartMs: start, rangeEndMs: end)

    let perPass = JudgeLine.chooseBeatsPerPass(bpm: chart.timing.bpm)
    _ = JudgeLine.periodMs(bpm: chart.timing.bpm, beatsPerPass: perPass)
    for t in [start, end, file.song.durationMs] + playable.prefix(20).map(\.t) {
        _ = (sweep.passIndex(Double(t)), sweep.yAt(t), sweep.directionAt(Double(t)))
    }
    for note in playable {
        _ = (note.headY(sweep), note.approachProgress(sweep, nowMs: Double(start)), note.endMs, note.x)
    }
    _ = usToFrames(end * 1_000, 192_000)
    _ = usToFrames(file.song.durationMs * 1_000, 192_000)

    let passes = PassPage.visibleRange(sweep, rangeStartMs: start, rangeEndMs: end)
    for index in [passes.lowerBound, passes.upperBound] {
        let page = PassPage(sweep, index)
        _ = (page.labelSpan(rangeStartMs: start, rangeEndMs: end), page.endMs, page.ySpeedPerMs, page.direction)
        _ = (page.timeAtY(0), page.timeAtY(1), page.yAtTime(page.startMs))
        _ = NoteHitTest.find(playable, page: page, x: 0.5, y: 0.5, hitRadius: Geometry.hitRadius)
    }
    let builder = GestureBuilder(chart)
    for t in [start, start + 1_000, end - 1] {
        _ = (builder.tap(t, 0.5), builder.holdPaused(t, 0.5, nil), builder.holdPaused(t, 0.5, t + 900))
        _ = (builder.holdPlaying(t, t + 900, 0.5), builder.nextGrid(t), builder.prevGrid(t))
        let line = LineRecorder(builder, startT: t, startX: 0.3)
        line.update(t + 700, 0.7)
        _ = line.finish()
    }

    let session = JudgeSession(playable, sweep: sweep)
    var time = Double(start)
    for note in playable.prefix(150) {
        time = max(time, Double(note.t))
        let y = sweep.yAt(note.t)
        session.onTouch(TouchEvent(timeMs: time, pointerId: 1, action: .down, x: note.x, y: y))
        if case .line(let line) = note {
            for point in line.points {
                session.onTouch(
                    TouchEvent(timeMs: Double(point.t), pointerId: 1, action: .move, x: point.x, y: sweep.yAt(point.t)))
            }
        }
        session.onTouch(TouchEvent(timeMs: Double(note.endMs), pointerId: 1, action: .up, x: note.x, y: y))
    }
    session.finish()

    let game = PlayGame(
        chart: chart, rangeStartMs: start, rangeEndMs: end, judgeConfig: JudgeConfig(), tPre: Geometry.defaultTPre,
        compensationMs: 0)
    let cues = PlayGame.HitCount()
    let frame = PlayGame.Frame(noteCount: game.notes.count)
    game.start()
    if let first = game.notes.first {
        game.onTouch(
            [TouchEvent(timeMs: Double(first.t), pointerId: 1, action: .down, x: first.x, y: first.headY(sweep))],
            cues: cues)
    }
    game.advance({ Double(start) + 5_000 }, cues: cues)
    let held = game.pause()
    let from = ResumeRule.resumeFromMs(
        pauseMs: Double(start) + 5_000, sweepPeriodMs: sweep.periodMs, tPre: game.tPre, activeStartsMs: held,
        sessionStartMs: game.leadStartMs)
    game.resume(fromJudgeMs: from, countdownEndMs: from + 3 * game.beatMs)
    _ = ResumeRule.countdownAt(nowMs: from, resumeEndMs: from + 3 * game.beatMs, beatMs: game.beatMs)
    game.snapshot(frame, displayMs: from)
    _ = game.finish()

    let state = EditState(chart, start, end)
    let edit = EditSession(state)
    for t in [start + 1_000, end - 1] {
        if case .added(let next, let note, _) = ChartEditing.add(edit.state, .tap(ChartEditing.manualTap(t, 0.5)), maxFingers: 2) {
            edit.commit(next)
            edit.commit(ChartEditing.remove(next, note))
            edit.undo()
        }
    }
    _ = ChartEditing.applyDensity(edit.state, [0.5, 1.3, 2.0][density % 3]).state.difficulty
    _ = RangeRules.plan(
        chart, oldStartMs: start, oldEndMs: end, newStartMs: start + 1_000, newEndMs: end + 1_000, hasMusic: true,
        songDurationMs: file.song.durationMs)

    var edited = file
    edited.chart = edit.state.chart
    _ = try ChartJson.decode(ChartJson.encode(file.chart))
    _ = try? LevelFileCodec.decode(LevelFileCodec.encode(edited))
}

private struct Tally {
    var total = 0
    var decoded = 0

    mutating func feed(_ text: String, _ label: @autoclosure () -> String) {
        total += 1
        if ProcessInfo.processInfo.environment["FUZZ_TRACE"] != nil {
            FileHandle.standardError.write(Data("fuzz #\(total) \(label())\n".utf8))
        }
        do {
            let file = try LevelFileCodec.decode(text)
            decoded += 1
            try exercise(file, density: total)
        } catch is LevelFileException {
        } catch {
            Issue.record("unexpected error \(error) for \(label())")
        }
    }
}

@Suite struct LevelFileFuzzTests {
    @Test(.timeLimit(.minutes(8))) func hostileLevelFilesNeverCrash() throws {
        let base = try JSONValue.parse(LevelFileCodec.encode(demoLevel(thinned: true)))
        let full = try JSONValue.parse(LevelFileCodec.encode(demoLevel(thinned: false)))
        var rng = Generator(state: 20_261_223)
        var tally = Tally()
        tally.feed(base.encoded(), "base")
        tally.feed(full.encoded(), "full")
        #expect(tally.decoded == 2)

        let paths = allPaths(base)
        let groups = Dictionary(grouping: paths.filter { !$0.0.isEmpty }, by: { pattern($0.0) })
        let names = groups.keys.sorted()
        func samples(_ name: String) -> [Path] {
            let all = groups[name]!.map(\.0)
            var picked = [all[0]]
            if all.count > 1 { picked.append(all[all.count - 1]) }
            if all.count > 2 { picked.append(all[Int.random(in: 1..<(all.count - 1), using: &rng)]) }
            return picked
        }
        func mutated(_ root: JSONValue, _ path: Path, _ change: (JSONValue) -> JSONValue?) -> JSONValue {
            replacing(root, path[...], change) ?? root
        }

        var numberPaths: [Path] = []
        for name in names {
            let picked = samples(name)
            if case .number = groups[name]![0].1 {
                numberPaths += picked
                for path in picked {
                    for value in extremes {
                        tally.feed(mutated(base, path) { _ in value }.encoded(), "\(name) = \(value.encoded().prefix(30))")
                    }
                }
            }
            for path in picked.prefix(2) {
                tally.feed(mutated(base, path) { _ in nil }.encoded(), "delete \(name)")
                for value in wrongTypes {
                    tally.feed(mutated(base, path) { _ in value }.encoded(), "\(name) as \(value.encoded())")
                }
                if case .array(let items) = groups[name]![0].1, !items.isEmpty {
                    let variants: [[JSONValue]] = [[], items.reversed(), items + items, [items[0]], [items[0], items[0]]]
                    for (i, variant) in variants.enumerated() {
                        tally.feed(mutated(base, path) { _ in .array(variant) }.encoded(), "\(name) array \(i)")
                    }
                }
            }
        }

        for name in names where groups[name]!.count > 1 {
            if case .number = groups[name]![0].1 {
                for value in extremes {
                    var next = base
                    for (path, _) in groups[name]! { next = mutated(next, path) { _ in value } }
                    tally.feed(next.encoded(), "every \(name) = \(value.encoded().prefix(30))")
                }
            }
        }

        let shifts: [Int64] = [1_000_000, 100_000_000, 999_000_000, 1_000_000_000_000 - 200_000]
        let timeNames = ["range.startMs", "range.endMs", "chart.analyzed.*.startMs", "chart.analyzed.*.endMs",
            "chart.notes.*.t", "chart.notes.*.p.*.0", "chart.timing.beats.*", "chart.sweep.originMs"]
        for shift in shifts {
            var next = base
            for (path, value) in paths where timeNames.contains(pattern(path)) || isPointTime(path) {
                if case .number(let text) = value, let time = Int64(text) {
                    next = mutated(next, path) { _ in .long(time + shift) }
                }
            }
            tally.feed(next.encoded(), "shift all times by \(shift)")
        }

        while tally.total < 5_200 {
            var next = base
            var label = "random:"
            for _ in 0..<Int.random(in: 2...4, using: &rng) {
                let path = numberPaths.randomElement(using: &rng)!
                let value: JSONValue =
                    Bool.random(using: &rng)
                    ? extremes.randomElement(using: &rng)!
                    : .long(Int64.random(in: -5...400_000, using: &rng))
                next = mutated(next, path) { _ in value }
                label += " \(pattern(path))=\(value.encoded().prefix(24))"
            }
            tally.feed(next.encoded(), label)
        }

        let bytes = Array(base.encoded().utf8)
        let noise = Array("{}[],:\"\\u-+.eE0123456789tfn \u{0}".utf8)
        for i in 0..<600 {
            var copy = bytes
            switch i % 3 {
            case 0: copy.removeLast(Int.random(in: 1..<copy.count, using: &rng))
            case 1:
                for _ in 0..<Int.random(in: 1...3, using: &rng) {
                    copy[Int.random(in: 0..<copy.count, using: &rng)] = noise.randomElement(using: &rng)!
                }
            default:
                copy.insert(
                    contentsOf: (0..<8).map { _ in noise.randomElement(using: &rng)! },
                    at: Int.random(in: 0..<copy.count, using: &rng))
            }
            tally.feed(String(decoding: copy, as: UTF8.self), "text \(i)")
        }

        print("level fuzz: \(tally.decoded) of \(tally.total) decoded")
        #expect(tally.total >= 5_000)
    }
}

private func isPointTime(_ path: Path) -> Bool {
    guard path.count >= 2, pattern(path).hasPrefix("chart.notes.*.p.*"), case .index(0) = path[path.count - 1]
    else { return false }
    return true
}
