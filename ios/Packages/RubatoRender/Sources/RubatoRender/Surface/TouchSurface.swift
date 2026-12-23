import RubatoCore

/// Where touches go. `judgeTimeMs` turns a touch's host time into the time the judge works in.
///
/// ```swift
/// TouchHandler(
///     judgeTimeMs: { Double(clock.songTimeAt($0)) / 1000 - compensationMs },
///     onTouch: { game.onTouch($0, cues: cues) },
///     onCancel: { player.pause(.touchCancelled) })
/// ```
public struct TouchHandler {
    public var judgeTimeMs: (_ hostNanos: Int64) -> Double
    public var onTouch: (_ events: [TouchEvent]) -> Void
    /// The system took the touches away: an alert, a system gesture, or more fingers than the device supports. No `.up` follows.
    public var onCancel: () -> Void

    public init(
        judgeTimeMs: @escaping (_ hostNanos: Int64) -> Double, onTouch: @escaping (_ events: [TouchEvent]) -> Void,
        onCancel: @escaping () -> Void
    ) {
        self.judgeTimeMs = judgeTimeMs
        self.onTouch = onTouch
        self.onCancel = onCancel
    }
}

#if os(iOS)
import SwiftUI
import UIKit

/// A clear multi-touch layer. Every finger keeps one id (0, 1, 2…) from down to up, and coalesced samples are reported in time order.
public struct TouchSurface: UIViewRepresentable {
    private let layout: PlayLayout
    private let handler: TouchHandler

    public init(layout: PlayLayout, handler: TouchHandler) {
        self.layout = layout
        self.handler = handler
    }

    public func makeUIView(context: Context) -> UIView {
        let view = TouchView()
        view.isMultipleTouchEnabled = true
        return view
    }

    public func updateUIView(_ view: UIView, context: Context) {
        let coordinator = context.coordinator
        let layout = layout
        let handler = handler
        (view as? TouchView)?.onSamples = { action, samples in
            if action == .cancel {
                coordinator.tracker.removeAll()
                return handler.onCancel()
            }
            let events = coordinator.tracker.events(action, samples, layout: layout, timeMs: handler.judgeTimeMs)
            if !events.isEmpty { handler.onTouch(events) }
        }
    }

    public func makeCoordinator() -> Coordinator { Coordinator() }

    @MainActor
    public final class Coordinator {
        var tracker = TouchTracker()
    }
}

struct SingleTouchSurface: UIViewRepresentable {
    let layout: PlayLayout
    let onTouch: (_ action: TouchAction, _ x: Double, _ y: Double, _ hostNanos: Int64) -> Void

    func makeUIView(context: Context) -> TouchView { TouchView() }

    func updateUIView(_ view: TouchView, context: Context) {
        view.onSamples = { [layout, onTouch] action, samples in
            for sample in samples {
                onTouch(
                    action, layout.playX(Float(sample.location.x)), layout.playY(Float(sample.location.y)), HostTime.nanos(sample.seconds))
            }
        }
    }
}

final class TouchView: UIView {
    var onSamples: (_ action: TouchAction, _ samples: [FingerSample]) -> Void = { _, _ in }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        onSamples(.down, touches.map(sample))
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        onSamples(.move, touches.flatMap { samples($0, event) })
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        onSamples(.move, touches.flatMap { samples($0, event).dropLast() })
        onSamples(.up, touches.map(sample))
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        onSamples(.cancel, touches.map(sample))
    }

    private func samples(_ touch: UITouch, _ event: UIEvent?) -> [FingerSample] {
        (event?.coalescedTouches(for: touch) ?? [touch]).map {
            FingerSample(finger: ObjectIdentifier(touch), seconds: $0.timestamp, location: $0.preciseLocation(in: self))
        }
    }

    private func sample(_ touch: UITouch) -> FingerSample {
        FingerSample(finger: ObjectIdentifier(touch), seconds: touch.timestamp, location: touch.preciseLocation(in: self))
    }
}
#endif
