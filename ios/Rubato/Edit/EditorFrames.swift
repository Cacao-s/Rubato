import QuartzCore
import RubatoCore
import RubatoKit

@MainActor
final class EditorFrames: ObservableObject {
    @Published private var changes = 0
    private var shown: (timeMs: Int64, gesture: Note?) = (.min, nil)
    private var link: CADisplayLink?

    func start(_ controller: EditorController) {
        stop()
        let link = CADisplayLink(target: Target(self, controller), selector: #selector(Target.step))
        link.preferredFrameRateRange = CAFrameRateRange(minimum: 60, maximum: 120, preferred: 120)
        link.add(to: .main, forMode: .common)
        self.link = link
    }

    func stop() {
        link?.invalidate()
        link = nil
    }

    private func step(_ controller: EditorController) {
        controller.tick()
        if controller.timeMs == shown.timeMs && controller.gesturePreview == shown.gesture { return }
        shown = (controller.timeMs, controller.gesturePreview)
        changes &+= 1
    }

    @MainActor
    private final class Target: NSObject {
        private weak var frames: EditorFrames?
        private weak var controller: EditorController?

        init(_ frames: EditorFrames, _ controller: EditorController) {
            self.frames = frames
            self.controller = controller
        }

        @objc func step(_ link: CADisplayLink) {
            guard let frames, let controller else { return link.invalidate() }
            frames.step(controller)
        }
    }
}
