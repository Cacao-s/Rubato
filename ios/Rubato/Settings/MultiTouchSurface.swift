import SwiftUI

struct FingerTouch: Identifiable, Equatable {
    let id: Int
    let location: CGPoint
}

struct MultiTouchSurface: UIViewRepresentable {
    var onDown: (_ timestamps: [TimeInterval]) -> Void = { _ in }
    var onChange: (_ fingers: [FingerTouch]) -> Void = { _ in }

    func makeUIView(context: Context) -> TouchView {
        let view = TouchView()
        view.isMultipleTouchEnabled = true
        view.backgroundColor = .clear
        return view
    }

    func updateUIView(_ view: TouchView, context: Context) {
        view.onDown = onDown
        view.onChange = onChange
    }

    final class TouchView: UIView {
        var onDown: ([TimeInterval]) -> Void = { _ in }
        var onChange: ([FingerTouch]) -> Void = { _ in }
        private var labels: [ObjectIdentifier: Int] = [:]
        private var locations: [Int: CGPoint] = [:]

        override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
            for touch in touches.sorted(by: { $0.timestamp < $1.timestamp }) {
                let label = (1...).first { candidate in !labels.values.contains(candidate) } ?? 1
                labels[ObjectIdentifier(touch)] = label
                locations[label] = touch.location(in: self)
            }
            onDown(touches.map(\.timestamp).sorted())
            report()
        }

        override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
            for touch in touches {
                if let label = labels[ObjectIdentifier(touch)] { locations[label] = touch.location(in: self) }
            }
            report()
        }

        override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) { lift(touches) }

        override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) { lift(touches) }

        private func lift(_ touches: Set<UITouch>) {
            for touch in touches {
                if let label = labels.removeValue(forKey: ObjectIdentifier(touch)) { locations[label] = nil }
            }
            report()
        }

        private func report() {
            onChange(locations.map { FingerTouch(id: $0.key, location: $0.value) }.sorted { $0.id < $1.id })
        }
    }
}
