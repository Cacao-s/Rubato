public final class JudgeSession {
    private static let none = -1
    private static let noPointer = Int.min
    private static let kindActive = 0
    private static let kindChain = 1
    private static let kindMiss = 2

    private final class Pointer {
        let id: Int
        var x: Double
        var y: Double
        var note = JudgeSession.none
        var chainedUntil = -Double.infinity

        init(id: Int, x: Double, y: Double) {
            self.id = id
            self.x = x
            self.y = y
        }
    }

    private let notes: [Note]
    private let sweep: Sweep
    private let config: JudgeConfig

    public let unitCount: Int

    private let order: [Int]
    private let sortedTimes: [Double]
    private let positionOf: [Int]
    private let headY: [Double]
    private let pointY: [[Double]]

    private var states: [NoteState]
    private var nextPoint: [Int]
    private var headGrade: [Grade?]
    private var headOffset: [Double]
    private var activatedAt: [Double]
    private var boundPointer: [Int]
    private var active: [Int] = []

    private var pointers: [Pointer] = []
    private var log: [Judgment] = []
    private var missCursor = 0
    private var chainScanTime = -Double.infinity
    private var now = -Double.infinity

    public init(_ notes: [Note], sweep: Sweep, config: JudgeConfig = JudgeConfig()) {
        self.notes = notes
        self.sweep = sweep
        self.config = config
        unitCount = notes.unitCount()
        order = notes.indices.sorted {
            if notes[$0].t != notes[$1].t { return notes[$0].t < notes[$1].t }
            if notes[$0].x != notes[$1].x { return notes[$0].x < notes[$1].x }
            return $0 < $1
        }
        sortedTimes = order.map { Double(notes[$0].t) }
        var positions = [Int](repeating: 0, count: notes.count)
        for (p, n) in order.enumerated() { positions[n] = p }
        positionOf = positions
        headY = notes.map { sweep.yAt($0.t) }
        pointY = notes.map { note in
            guard case .line(let line) = note else { return [] }
            return line.points.map { sweep.yAt($0.t) }
        }
        states = Array(repeating: .pending, count: notes.count)
        nextPoint = Array(repeating: 0, count: notes.count)
        headGrade = Array(repeating: nil, count: notes.count)
        headOffset = Array(repeating: 0, count: notes.count)
        activatedAt = Array(repeating: 0, count: notes.count)
        boundPointer = Array(repeating: Self.noPointer, count: notes.count)
    }

    public var judgments: [Judgment] { log }

    public func state(_ noteIndex: Int) -> NoteState { states[noteIndex] }

    public func activeHoldGrade(_ noteIndex: Int) -> Grade? { states[noteIndex] == .active ? headGrade[noteIndex] : nil }

    public var isFinished: Bool { states.allSatisfy { $0 == .done } }

    @discardableResult
    public func onTouch(_ event: TouchEvent) -> [JudgeEvent] {
        var out: [JudgeEvent] = []
        let time = event.timeMs
        advance(time, &out)
        switch event.action {
        case .down:
            if pointer(event.pointerId) != nil { release(event.pointerId, time, &out) }
            let pointer = Pointer(id: event.pointerId, x: event.x, y: event.y)
            pointers.append(pointer)
            press(pointer, time, &out)
        case .move:
            if let pointer = pointer(event.pointerId) {
                pointer.x = event.x
                pointer.y = event.y
                if pointer.note == Self.none && pointer.chainedUntil >= time { chainOnMove(pointer, time, &out) }
            }
        case .up:
            release(event.pointerId, time, &out)
        case .cancel:
            cancel(event.pointerId, &out)
            return out
        }
        advance(time, &out)
        return out
    }

    @discardableResult
    public func advanceTo(_ timeMs: Double) -> [JudgeEvent] {
        var out: [JudgeEvent] = []
        advance(timeMs, &out)
        return out
    }

    @discardableResult
    public func cancelAll() -> [JudgeEvent] {
        var out: [JudgeEvent] = []
        for id in pointers.map(\.id) { cancel(id, &out) }
        return out
    }

    @discardableResult
    public func finish() -> [JudgeEvent] { advanceTo(Double.infinity) }

    private func pointer(_ id: Int) -> Pointer? { pointers.first { $0.id == id } }

    private func removePointer(_ id: Int) -> Pointer? {
        guard let index = pointers.firstIndex(where: { $0.id == id }) else { return nil }
        return pointers.remove(at: index)
    }

    private func advance(_ limit: Double, _ out: inout [JudgeEvent]) {
        if limit < now {
            now = limit
            chainScanTime = min(chainScanTime, limit)
            return
        }
        while true {
            var bestTime = Double.infinity
            var bestKind = Int.max
            var bestNote = Self.none
            func offer(_ time: Double, _ kind: Int, _ note: Int) {
                if time < bestTime || (time == bestTime && kind < bestKind)
                    || (time == bestTime && kind == bestKind && positionOf[note] < positionOf[bestNote])
                {
                    bestTime = time
                    bestKind = kind
                    bestNote = note
                }
            }

            for n in active {
                let due: Double
                switch notes[n] {
                case .hold: due = Double(notes[n].endMs)
                case .line(let line): due = Double(line.points[nextPoint[n]].t)
                case .tap: continue
                }
                if due <= limit { offer(due, Self.kindActive, n) }
            }

            let chainLimit = min(limit, latestChain())
            if chainLimit > chainScanTime {
                let candidate = nextPendingLineAfter(chainScanTime)
                if candidate != Self.none && Double(notes[candidate].t) <= chainLimit {
                    offer(Double(notes[candidate].t), Self.kindChain, candidate)
                }
            }

            while missCursor < order.count && states[order[missCursor]] != .pending { missCursor += 1 }
            if missCursor < order.count {
                let n = order[missCursor]
                let due = Double(notes[n].t) + config.goodMs
                if due < limit { offer(due, Self.kindMiss, n) }
            }

            if bestNote == Self.none { break }
            switch bestKind {
            case Self.kindActive:
                progressActive(bestNote, bestTime, &out)
            case Self.kindChain:
                chainAt(bestTime, &out)
                chainScanTime = bestTime
            default:
                miss(bestNote, bestTime, &out)
            }
        }
        now = limit
        chainScanTime = max(chainScanTime, limit)
    }

    private func progressActive(_ n: Int, _ due: Double, _ out: inout [JudgeEvent]) {
        let time = max(due, activatedAt[n])
        switch notes[n] {
        case .hold:
            emit(Judgment(noteIndex: n, pointIndex: 0, grade: headGrade[n]!, timeMs: time, offsetMs: headOffset[n]), &out)
            finishActive(n)
        case .line(let line):
            let index = nextPoint[n]
            let pointer = pointer(boundPointer[n])!
            let point = line.points[index]
            let distance = Geometry.distance(pointer.x, pointer.y, point.x, pointY[n][index])
            let grade: Grade = distance <= config.lineFollowRadius ? .perfect : .miss
            emit(Judgment(noteIndex: n, pointIndex: index + 1, grade: grade, timeMs: time, offsetMs: nil), &out)
            nextPoint[n] = index + 1
            if nextPoint[n] == line.points.count {
                finishActive(n)
                pointer.chainedUntil = time + config.lineChainWindowMs
                chainImmediately(pointer, time, &out)
            }
        case .tap:
            preconditionFailure("tap is never active")
        }
    }

    private func miss(_ n: Int, _ time: Double, _ out: inout [JudgeEvent]) {
        for unit in 0..<notes[n].unitCount {
            emit(Judgment(noteIndex: n, pointIndex: unit, grade: .miss, timeMs: time, offsetMs: nil), &out)
        }
        states[n] = .done
    }

    private func press(_ pointer: Pointer, _ time: Double, _ out: inout [JudgeEvent]) {
        let n = findHittable(pointer, time, lineOnly: false)
        if n == Self.none { return }
        let offset = time - Double(notes[n].t)
        start(n, pointer, config.gradeFor(offset)!, offset, time, &out)
    }

    private func chainImmediately(_ pointer: Pointer, _ time: Double, _ out: inout [JudgeEvent]) {
        let n = findHittable(pointer, time, lineOnly: true)
        if n == Self.none { return }
        let offset = time - Double(notes[n].t)
        start(n, pointer, config.gradeFor(offset)!, offset, time, &out)
    }

    private func chainAt(_ time: Double, _ out: inout [JudgeEvent]) {
        var position = firstPositionAtOrAfter(time)
        while position < order.count && sortedTimes[position] <= time {
            let n = order[position]
            position += 1
            if states[n] == .pending && notes[n].kind == .line { chainAtHead(n, &out) }
        }
    }

    private func chainAtHead(_ n: Int, _ out: inout [JudgeEvent]) {
        let note = notes[n]
        let time = Double(note.t)
        var chosen: Pointer?
        var chosenDistance = Double.infinity
        for pointer in pointers {
            if pointer.note != Self.none || pointer.chainedUntil < time { continue }
            let distance = Geometry.distance(pointer.x, pointer.y, note.x, headY[n])
            if distance <= config.hitRadius && distance < chosenDistance {
                chosen = pointer
                chosenDistance = distance
            }
        }
        if let chosen { start(n, chosen, .perfect, 0.0, time, &out) }
    }

    private func chainOnMove(_ pointer: Pointer, _ time: Double, _ out: inout [JudgeEvent]) {
        let n = findHittable(pointer, time, lineOnly: true)
        if n == Self.none { return }
        let offset = time - Double(notes[n].t)
        start(n, pointer, config.gradeFor(offset)!, offset, time, &out)
    }

    private func start(
        _ n: Int, _ pointer: Pointer, _ grade: Grade, _ offset: Double, _ time: Double, _ out: inout [JudgeEvent]
    ) {
        switch notes[n] {
        case .tap:
            emit(Judgment(noteIndex: n, pointIndex: 0, grade: grade, timeMs: time, offsetMs: offset), &out)
            states[n] = .done
        case .hold:
            activate(n, pointer, grade, offset, time)
            out.append(.holdPressed(noteIndex: n, grade: grade, offsetMs: offset, timeMs: time))
        case .line(let line):
            emit(Judgment(noteIndex: n, pointIndex: 0, grade: grade, timeMs: time, offsetMs: offset), &out)
            activate(n, pointer, grade, offset, time)
            if line.points.isEmpty { finishActive(n) }
        }
    }

    private func activate(_ n: Int, _ pointer: Pointer, _ grade: Grade, _ offset: Double, _ time: Double) {
        states[n] = .active
        headGrade[n] = grade
        headOffset[n] = offset
        activatedAt[n] = time
        nextPoint[n] = 0
        boundPointer[n] = pointer.id
        pointer.note = n
        pointer.chainedUntil = -Double.infinity
        active.append(n)
    }

    private func finishActive(_ n: Int) {
        states[n] = .done
        pointer(boundPointer[n])?.note = Self.none
        boundPointer[n] = Self.noPointer
        active.removeAll { $0 == n }
    }

    private func release(_ pointerId: Int, _ time: Double, _ out: inout [JudgeEvent]) {
        guard let pointer = removePointer(pointerId) else { return }
        let n = pointer.note
        if n == Self.none { return }
        switch notes[n] {
        case .hold:
            let held = time >= Double(notes[n].endMs) - config.holdReleaseToleranceMs
            emit(
                Judgment(
                    noteIndex: n, pointIndex: 0, grade: held ? headGrade[n]! : .miss, timeMs: time,
                    offsetMs: held ? headOffset[n] : nil), &out)
        case .line(let line):
            for index in stride(from: nextPoint[n], to: line.points.count, by: 1) {
                emit(Judgment(noteIndex: n, pointIndex: index + 1, grade: .miss, timeMs: time, offsetMs: nil), &out)
            }
        case .tap:
            break
        }
        finishActive(n)
    }

    private func cancel(_ pointerId: Int, _ out: inout [JudgeEvent]) {
        guard let pointer = removePointer(pointerId) else { return }
        let n = pointer.note
        if n == Self.none { return }
        let voided = log.filter { $0.noteIndex == n }
        log.removeAll { $0.noteIndex == n }
        states[n] = .pending
        headGrade[n] = nil
        nextPoint[n] = 0
        boundPointer[n] = Self.noPointer
        active.removeAll { $0 == n }
        missCursor = min(missCursor, positionOf[n])
        out.append(.voided(noteIndex: n, judgments: voided))
    }

    private func findHittable(_ pointer: Pointer, _ time: Double, lineOnly: Bool) -> Int {
        let to = lineOnly ? time : time + config.goodMs
        var best = Self.none
        var bestDistance = Double.infinity
        var position = firstPositionAtOrAfter(time - config.goodMs)
        while position < order.count && sortedTimes[position] <= to {
            let n = order[position]
            position += 1
            if states[n] != .pending { continue }
            if lineOnly && notes[n].kind != .line { continue }
            if config.gradeFor(time - Double(notes[n].t)) == nil { continue }
            if best != Self.none && notes[n].t > notes[best].t { break }
            let distance = Geometry.distance(pointer.x, pointer.y, notes[n].x, headY[n])
            if distance <= config.hitRadius && distance < bestDistance {
                best = n
                bestDistance = distance
            }
        }
        return best
    }

    private func nextPendingLineAfter(_ time: Double) -> Int {
        var position = firstPositionAfter(time)
        while position < order.count {
            let n = order[position]
            if states[n] == .pending && notes[n].kind == .line { return n }
            position += 1
        }
        return Self.none
    }

    private func latestChain() -> Double {
        var latest = -Double.infinity
        for pointer in pointers where pointer.note == Self.none && pointer.chainedUntil > latest {
            latest = pointer.chainedUntil
        }
        return latest
    }

    private func firstPositionAtOrAfter(_ time: Double) -> Int {
        var low = 0
        var high = sortedTimes.count
        while low < high {
            let mid = (low + high) / 2
            if sortedTimes[mid] < time { low = mid + 1 } else { high = mid }
        }
        return low
    }

    private func firstPositionAfter(_ time: Double) -> Int {
        var low = 0
        var high = sortedTimes.count
        while low < high {
            let mid = (low + high) / 2
            if sortedTimes[mid] <= time { low = mid + 1 } else { high = mid }
        }
        return low
    }

    private func emit(_ judgment: Judgment, _ out: inout [JudgeEvent]) {
        log.append(judgment)
        out.append(.judged(judgment))
    }
}
