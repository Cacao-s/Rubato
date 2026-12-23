import CoreGraphics
import RubatoCore

struct FingerSample {
    let finger: ObjectIdentifier
    let seconds: Double
    let location: CGPoint
}

struct TouchTracker {
    private var ids: [ObjectIdentifier: Int] = [:]

    mutating func events(
        _ action: TouchAction, _ samples: [FingerSample], layout: PlayLayout, timeMs: (_ hostNanos: Int64) -> Double
    ) -> [TouchEvent] {
        samples.stableSorted { $0.seconds }.compactMap { sample in
            guard let id = action == .down ? add(sample.finger) : ids[sample.finger] else { return nil }
            if action == .up || action == .cancel { ids[sample.finger] = nil }
            return TouchEvent(
                timeMs: timeMs(HostTime.nanos(sample.seconds)), pointerId: id, action: action,
                x: layout.playX(Float(sample.location.x)), y: layout.playY(Float(sample.location.y)))
        }
    }

    mutating func removeAll() { ids.removeAll() }

    private mutating func add(_ finger: ObjectIdentifier) -> Int {
        let used = Set(ids.values)
        let id = (0...).first { !used.contains($0) }!
        ids[finger] = id
        return id
    }
}
