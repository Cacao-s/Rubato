import SwiftUI

private struct EdgeSwipeRecognizer: UIViewRepresentable {
    let reach: CGFloat
    let action: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(action) }

    func makeUIView(context: Context) -> HostFinder {
        let view = HostFinder()
        view.isUserInteractionEnabled = false
        view.coordinator = context.coordinator
        return view
    }

    func updateUIView(_ view: HostFinder, context: Context) {
        context.coordinator.reach = reach
        context.coordinator.action = action
    }

    static func dismantleUIView(_ view: HostFinder, coordinator: Coordinator) {
        coordinator.detach()
    }

    final class HostFinder: UIView {
        weak var coordinator: Coordinator?

        override func didMoveToWindow() {
            super.didMoveToWindow()
            if let host = window?.rootViewController?.view { coordinator?.attach(to: host) } else { coordinator?.detach() }
        }
    }

    @MainActor
    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var reach: CGFloat = 0
        var action: () -> Void
        private lazy var recognizer: UIPanGestureRecognizer = {
            let recognizer = UIPanGestureRecognizer(target: self, action: #selector(handle))
            recognizer.maximumNumberOfTouches = 1
            recognizer.delegate = self
            return recognizer
        }()

        init(_ action: @escaping () -> Void) {
            self.action = action
        }

        func attach(to host: UIView) {
            detach()
            host.addGestureRecognizer(recognizer)
        }

        func detach() {
            recognizer.view?.removeGestureRecognizer(recognizer)
        }

        func gestureRecognizer(_ recognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
            touch.location(in: recognizer.view).x < reach
        }

        func gestureRecognizerShouldBegin(_ recognizer: UIGestureRecognizer) -> Bool {
            let velocity = self.recognizer.velocity(in: self.recognizer.view)
            return velocity.x > abs(velocity.y)
        }

        func gestureRecognizer(_ recognizer: UIGestureRecognizer, shouldBeRequiredToFailBy other: UIGestureRecognizer) -> Bool {
            other is UIPanGestureRecognizer
        }

        @objc private func handle(_ recognizer: UIPanGestureRecognizer) {
            guard recognizer.state == .ended, let view = recognizer.view else { return }
            let distance = recognizer.translation(in: view).x
            let speed = recognizer.velocity(in: view).x
            if distance > 80 || (distance > 24 && speed > 500) { action() }
        }
    }
}

private struct EdgeSwipeBack: ViewModifier {
    @Environment(\.layout) private var layout
    @Environment(\.swipesBack) private var swipesBack
    let action: () -> Void

    func body(content: Content) -> some View {
        content
            .background { if swipesBack { EdgeSwipeRecognizer(reach: min(layout.margin, 24), action: action).accessibilityHidden(true) } }
            .accessibilityAction(.escape, action)
    }
}

extension EnvironmentValues {
    @Entry var swipesBack = true
}

extension View {
    @ViewBuilder
    func edgeSwipeBack(_ action: (() -> Void)?) -> some View {
        if let action { modifier(EdgeSwipeBack(action: action)) } else { self }
    }
}
