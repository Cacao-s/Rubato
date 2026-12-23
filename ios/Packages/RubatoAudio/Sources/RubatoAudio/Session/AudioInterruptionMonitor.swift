import Foundation
import RubatoCore

@MainActor
public final class AudioInterruptionMonitor {
    public enum Reason: CaseIterable, Sendable {
        case focusLoss
        case focusLossTransient
        case becomingNoisy
        case outputChanged
        case hostPaused
        case mediaServicesReset
    }

    public struct Interruption: Equatable, Sendable {
        public var reason: Reason
        public var output: OutputDevice?

        public init(reason: Reason, output: OutputDevice?) {
            self.reason = reason
            self.output = output
        }
    }

    public private(set) var currentOutput: OutputDevice?

    private let session: any AudioSessionControlling
    private let listener: @MainActor (Interruption) -> Void
    private var observers: [any NSObjectProtocol] = []
    private var started = false

    public convenience init(listener: @escaping @MainActor (Interruption) -> Void) {
        self.init(session: SystemAudioSession.shared, listener: listener)
    }

    init(session: any AudioSessionControlling, listener: @escaping @MainActor (Interruption) -> Void) {
        self.session = session
        self.listener = listener
    }

    public func start() {
        guard !started else { return }
        started = true
        currentOutput = session.currentOutput
        observers = session.observe { [weak self] in self?.handle($0) }
    }

    public func stop() {
        guard started else { return }
        started = false
        session.removeObservers(observers)
        observers = []
        abandonFocus()
    }

    public func requestFocus() throws {
        try session.activate(ObjectIdentifier(self))
        currentOutput = session.currentOutput
    }

    public func abandonFocus() { session.deactivate(ObjectIdentifier(self)) }

    public func onHostPaused() { notify(.hostPaused) }

    func onOutputStopped() {
        if !checkOutput() { notify(.outputChanged) }
    }

    private func handle(_ event: AudioSessionEvent) {
        guard started else { return }
        switch event {
        case .interruptionBegan: notify(.focusLossTransient)
        case .routeDisconnected: if !checkOutput() { notify(.becomingNoisy) }
        case .routeChanged: checkOutput()
        case .mediaServicesReset: notify(.mediaServicesReset)
        }
    }

    @discardableResult
    private func checkOutput() -> Bool {
        let previous = currentOutput
        let now = session.currentOutput
        if now == previous { return false }
        currentOutput = now
        notify(now?.kind == .speaker && previous != nil ? .becomingNoisy : .outputChanged)
        return true
    }

    private func notify(_ reason: Reason) { listener(Interruption(reason: reason, output: currentOutput)) }
}
