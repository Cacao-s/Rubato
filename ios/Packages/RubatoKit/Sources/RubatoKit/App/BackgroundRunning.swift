#if os(iOS)
    import UIKit
#endif

/// Asks the system to let work finish after the app leaves the foreground.
@MainActor public protocol BackgroundRunning: AnyObject {
    func begin(_ name: String) -> Int
    func end(_ token: Int)
}

@MainActor public final class NoBackgroundTime: BackgroundRunning {
    public init() {}
    public func begin(_ name: String) -> Int { 0 }
    public func end(_ token: Int) {}
}

#if os(iOS)
    @MainActor public final class BackgroundTime: BackgroundRunning {
        private var tasks: [Int: UIBackgroundTaskIdentifier] = [:]
        private var next = 0

        public init() {}

        public func begin(_ name: String) -> Int {
            next += 1
            let token = next
            tasks[token] = UIApplication.shared.beginBackgroundTask(withName: name) { [weak self] in
                MainActor.assumeIsolated { self?.end(token) }
            }
            return token
        }

        public func end(_ token: Int) {
            guard let task = tasks.removeValue(forKey: token), task != .invalid else { return }
            UIApplication.shared.endBackgroundTask(task)
        }
    }
#endif
