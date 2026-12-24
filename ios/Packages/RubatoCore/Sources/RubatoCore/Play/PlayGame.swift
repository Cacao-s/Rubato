public final class PlayGame {
    public static let leadExtraMs = 1_000.0
    public static let fadeOutMs = 1_000.0
    public static let effectLifetimeMs = 600.0

    public struct Effect: Equatable, Sendable {
        public var noteIndex: Int
        public var x: Double
        public var y: Double
        public var grade: Grade
        public var bornMs: Double
        public var showText: Bool
        public var burst: Bool
        public var fadeRadius: Double

        public init(
            noteIndex: Int, x: Double, y: Double, grade: Grade, bornMs: Double, showText: Bool, burst: Bool,
            fadeRadius: Double
        ) {
            self.noteIndex = noteIndex
            self.x = x
            self.y = y
            self.grade = grade
            self.bornMs = bornMs
            self.showText = showText
            self.burst = burst
            self.fadeRadius = fadeRadius
        }
    }

    public final class HitCount {
        public var normal = 0
        public var soft = 0

        public init() {}

        public func clear() {
            normal = 0
            soft = 0
        }
    }

    public final class Frame {
        public var states: [NoteState?]
        public var effects: [Effect] = []
        public var score: Int64 = 0
        public var combo = 0
        public var running = false
        public var countdownEndMs = -Double.infinity

        public init(noteCount: Int) {
            states = Array(repeating: nil, count: noteCount)
        }
    }

    public let chart: Chart
    public let rangeStartMs: Int64
    public let rangeEndMs: Int64
    public let judgeConfig: JudgeConfig
    public let tPre: TPre
    public var compensationMs: Double

    public let notes: [Note]
    public let sweep: Sweep
    public let unitCount: Int
    public let leadStartMs: Double
    public let endMs: Double
    public let beatMs: Double
    public let order: [Int]
    public let sortedTimes: [Int64]
    public let maxSpanMs: Int64

    private var session: JudgeSession
    private var tracker: ScoreTracker
    private var shown: ScoreTracker
    private var unrevealed: [Int: [Judgment]] = [:]
    private var effects: [Effect] = []
    private var running = false
    private var countdownEndMs = -Double.infinity
    private var offsetSum = 0.0
    private var offsetCount = 0

    public init(
        chart: Chart, rangeStartMs: Int64, rangeEndMs: Int64, judgeConfig: JudgeConfig, tPre: TPre,
        compensationMs: Double
    ) {
        self.chart = chart
        self.rangeStartMs = rangeStartMs
        self.rangeEndMs = rangeEndMs
        self.judgeConfig = judgeConfig
        self.tPre = tPre
        self.compensationMs = compensationMs
        let notes = chart.playableNotes(rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs)
        self.notes = notes
        sweep = chart.sweep
        unitCount = notes.unitCount()
        leadStartMs = Double(rangeStartMs) - tPre.passes * Double(chart.sweep.periodMs) - Self.leadExtraMs
        endMs = Double(rangeEndMs) + Self.fadeOutMs
        beatMs = chart.timing.bpm > 0 ? 60_000.0 / chart.timing.bpm : 500.0
        order = notes.indices.stableSorted { notes[$0].t }
        sortedTimes = order.map { notes[$0].t }
        maxSpanMs = notes.map { $0.endMs - $0.t }.max() ?? 0
        session = JudgeSession(notes, sweep: chart.sweep, config: judgeConfig)
        tracker = ScoreTracker(max(1, unitCount))
        shown = ScoreTracker(max(1, unitCount))
    }

    public var isRunning: Bool { running }

    public func start() { running = true }

    public func onTouch(_ events: [TouchEvent], cues: HitCount) {
        if !running { return }
        for event in events { handle(session.onTouch(event), cues) }
    }

    public func advance(_ judgeNow: () -> Double, cues: HitCount) {
        if !running { return }
        handle(session.advanceTo(judgeNow()), cues)
    }

    public func pause() -> [Int64] {
        running = false
        let activeStarts = notes.indices.filter { session.state($0) == .active }.map { notes[$0].t }
        handle(session.cancelAll(), HitCount())
        return activeStarts
    }

    public func resume(fromJudgeMs: Double, countdownEndMs: Double) {
        handle(session.advanceTo(fromJudgeMs), HitCount())
        effects.removeAll()
        self.countdownEndMs = countdownEndMs
        running = true
    }

    public func restart() {
        session = JudgeSession(notes, sweep: sweep, config: judgeConfig)
        tracker = ScoreTracker(max(1, unitCount))
        shown = ScoreTracker(max(1, unitCount))
        unrevealed.removeAll()
        effects.removeAll()
        countdownEndMs = -Double.infinity
        offsetSum = 0.0
        offsetCount = 0
        running = false
    }

    public func finish() -> ScoreSummary {
        running = false
        handle(session.finish(), HitCount())
        return summary()
    }

    public func summary() -> ScoreSummary {
        var out = tracker.summary()
        out.maxCombo = shown.maxCombo
        return out
    }

    public func combo() -> Int { shown.combo }

    public func meanOffset() -> (Double, Int)? {
        offsetCount == 0 ? nil : (offsetSum / Double(offsetCount), offsetCount)
    }

    public func snapshot(_ out: Frame, displayMs: Double) {
        for i in notes.indices { out.states[i] = session.state(i) }
        effects.removeAll { displayMs - $0.bornMs > Self.effectLifetimeMs }
        out.effects = effects
        out.score = shown.score
        out.combo = shown.combo
        out.running = running
        out.countdownEndMs = countdownEndMs
    }

    private func handle(_ events: [JudgeEvent], _ cues: HitCount) {
        for event in events {
            switch event {
            case .judged(let j):
                tracker.add(j.grade)
                let note = notes[j.noteIndex]
                if let offset = j.offsetMs, j.pointIndex == 0, note.kind != .hold {
                    offsetSum += offset
                    offsetCount += 1
                }
                if j.grade != .miss && note.kind != .hold {
                    if note.kind == .line && j.pointIndex > 0 { cues.soft += 1 } else { cues.normal += 1 }
                }
                if note.unitCount == 1 {
                    reveal(note, [j])
                } else {
                    unrevealed[j.noteIndex, default: []].append(j)
                    if let units = unrevealed[j.noteIndex], units.count == note.unitCount {
                        unrevealed[j.noteIndex] = nil
                        reveal(note, units)
                    }
                }
            case .holdPressed(_, _, let offsetMs, _):
                offsetSum += offsetMs
                offsetCount += 1
                cues.normal += 1
            case .voided(let noteIndex, _):
                tracker = ScoreTracker.of(session.judgments.map(\.grade), totalUnits: max(1, unitCount))
                unrevealed[noteIndex] = nil
                effects.removeAll { $0.noteIndex == noteIndex }
            }
        }
    }

    private func reveal(_ note: Note, _ units: [Judgment]) {
        for unit in units { shown.add(unit.grade) }
        let last = units[units.count - 1]
        let born = last.timeMs + compensationMs
        guard let firstMiss = units.firstIndex(where: { $0.grade == .miss }) else {
            let (x, y) = positionOf(note, last.pointIndex)
            effects.append(
                Effect(
                    noteIndex: last.noteIndex, x: x, y: y, grade: units[0].grade, bornMs: born, showText: true,
                    burst: true, fadeRadius: 0.0))
            return
        }
        for (index, unit) in units.enumerated() where unit.grade == .miss {
            let (x, y) = positionOf(note, unit.pointIndex)
            let radius = unit.pointIndex > 0 ? Geometry.lineDotRadius : Geometry.noteRadius
            effects.append(
                Effect(
                    noteIndex: unit.noteIndex, x: x, y: y, grade: .miss, bornMs: born, showText: index == firstMiss,
                    burst: false, fadeRadius: radius))
        }
    }

    private func positionOf(_ note: Note, _ pointIndex: Int) -> (Double, Double) {
        if case .line(let line) = note, pointIndex > 0 {
            let point = line.points[pointIndex - 1]
            return (point.x, point.y(sweep))
        }
        return (note.x, note.headY(sweep))
    }
}
