public enum ChartValidator {
    public static let maxNotes = 20_000
    private static let maxReported = 20
    public static let maxTimeMs: Int64 = 1_000_000_000

    public static func requireValid(_ chart: Chart) throws {
        if chart.geometryVersion > Geometry.version {
            throw ChartTooNewException(field: "geo", found: chart.geometryVersion, supported: Geometry.version)
        }
        let problems = problems(chart)
        if !problems.isEmpty {
            throw ChartFormatException(problems.prefix(maxReported).joined(separator: "; "))
        }
    }

    public static func problems(_ chart: Chart) -> [String] {
        var out: [String] = []
        if chart.geometryVersion < 1 { out.append("geo must be >= 1") }
        if chart.geometryVersion > Geometry.version {
            out.append("geo \(chart.geometryVersion) is newer than \(Geometry.version)")
        }

        let timing = chart.timing
        if !(timing.bpm > 0) { out.append("timing.bpm must be > 0") }
        if zip(timing.beats, timing.beats.dropFirst()).contains(where: { $1 <= $0 }) {
            out.append("timing.beats must be strictly increasing")
        }
        if zip(timing.bars, timing.bars.dropFirst()).contains(where: { $1 <= $0 }) {
            out.append("timing.bars must be strictly increasing")
        }
        if timing.bars.contains(where: { !timing.beats.indices.contains($0) }) {
            out.append("timing.bars must index into timing.beats")
        }

        let sweep = chart.sweep
        if sweep.periodMs <= 0 { out.append("sweep.periodMs must be > 0") }
        if !(sweep.yTop >= 0.0 && sweep.yTop < sweep.yBot && sweep.yBot <= 1.0) {
            out.append("sweep needs 0 <= yTop < yBot <= 1")
        }

        if !(chart.density.value >= 0.5 && chart.density.value <= 2.0) { out.append("density.value must be 0.5..2.0") }
        if chart.density.base < 0 { out.append("density.base must be >= 0") }

        for (i, span) in chart.analyzed.enumerated() where span.startMs < 0 || span.endMs <= span.startMs {
            out.append("analyzed[\(i)] needs 0 <= startMs < endMs")
        }
        for (i, (a, b)) in zip(chart.analyzed, chart.analyzed.dropFirst()).enumerated() where b.startMs < a.endMs {
            out.append("analyzed[\(i + 1)] must start after analyzed[\(i)] ends")
        }

        if !timesAreSane(chart) { return out + ["a time value is out of range"] }

        if chart.notes.count > maxNotes { out.append("too many notes: \(chart.notes.count) > \(maxNotes)") }
        for (i, note) in chart.notes.enumerated() {
            for problem in noteProblems(note, chart.analyzed, chart.sweep) { out.append("notes[\(i)]: \(problem)") }
        }
        return out
    }

    private static func timesAreSane(_ chart: Chart) -> Bool {
        func sane(_ t: Int64) -> Bool { t >= -maxTimeMs && t <= maxTimeMs }
        return sane(chart.sweep.periodMs) && sane(chart.sweep.originMs)
            && chart.timing.beats.allSatisfy(sane)
            && chart.analyzed.allSatisfy { sane($0.startMs) && sane($0.endMs) }
            && chart.notes.allSatisfy { note in
                switch note {
                case .tap(let n): sane(n.t)
                case .hold(let n): sane(n.t) && sane(n.durationMs)
                case .line(let n): sane(n.t) && n.points.allSatisfy { sane($0.t) }
                }
            }
    }

    public static func rangeProblems(_ chart: Chart, rangeStartMs: Int64, rangeEndMs: Int64) -> [String] {
        if rangeStartMs < 0 || rangeEndMs <= rangeStartMs { return ["range needs 0 <= start < end"] }
        var out: [String] = []
        if !isCovered(chart.analyzed, rangeStartMs, rangeEndMs) { out.append("range is not inside the analyzed spans") }
        let playable = chart.playableNotes(rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs)
        if playable.isEmpty { out.append("no enabled note in range") }
        let simultaneous = ChartStats.maxSimultaneous(playable)
        if simultaneous > ChartStats.maxSimultaneousManual {
            out.append("too many simultaneous notes: \(simultaneous) > \(ChartStats.maxSimultaneousManual)")
        }
        return out
    }

    private static func noteProblems(_ note: Note, _ analyzed: [AnalyzedSpan], _ sweep: Sweep) -> [String] {
        var out: [String] = []
        if note.t < 0 { out.append("t must be >= 0") }
        if !(note.x >= 0.0 && note.x <= 1.0) { out.append("x must be 0..1") }
        switch note {
        case .tap: break
        case .hold(let hold):
            if hold.durationMs <= 0 { out.append("hold d must be > 0") }
        case .line(let line):
            if line.points.isEmpty { out.append("line p needs at least 1 point") }
            var previous = line.t
            for point in line.points {
                if point.t <= previous {
                    out.append("line p times must be strictly increasing and after t")
                    break
                }
                previous = point.t
            }
            let inRange = line.points.allSatisfy { $0.x >= 0.0 && $0.x <= 1.0 }
            if !inRange { out.append("line p x must be 0..1") }
            if !line.points.isEmpty && inRange && sweep.periodMs > 0 && sweep.yTop < sweep.yBot {
                let flat = line.firstFlatSegment(sweep)
                if flat >= 0 { out.append("line segment \(flat) is flatter than \(Geometry.lineMinAngleDeg) degrees") }
            }
        }
        switch note.source {
        case .auto:
            if let importance = note.importance {
                if !(importance >= 0.0 && importance <= 1.0) { out.append("i must be 0..1") }
            } else {
                out.append("auto note needs i")
            }
        case .manual:
            if !note.enabled { out.append("manual note must be on") }
        }
        if !analyzed.contains(where: { note.t >= $0.startMs && note.t <= $0.endMs }) {
            out.append("t is outside the analyzed spans")
        }
        return out
    }

    private static func isCovered(_ spans: [AnalyzedSpan], _ startMs: Int64, _ endMs: Int64) -> Bool {
        var covered = startMs
        for span in spans.stableSorted(by: { $0.startMs }) {
            if span.startMs > covered { break }
            if span.endMs > covered { covered = span.endMs }
            if covered >= endMs { return true }
        }
        return covered >= endMs
    }
}
