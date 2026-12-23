import Combine
import QuartzCore
#if os(iOS)
import UIKit
#endif

/// Calls ``onFrame`` once per display refresh with the host time the frame will be on screen, then redraws the surface.
/// Returning `false` stops the clock on that frame until ``wake()``.
///
/// ```swift
/// clock.onFrame = { [weak player] presentNanos in
///     player?.prepareFrame(presentNanos: presentNanos) ?? false
/// }
/// player.onStateChange = { clock.wake() }
/// ```
@MainActor
public final class FrameClock: ObservableObject {
    @Published public private(set) var frame = 0

    public var onFrame: (_ presentNanos: Int64) -> Bool = { _ in false }
    private(set) var isRunning = false
    private var attached = false
    private var wakeRequested = false
    #if os(iOS)
    private var link: CADisplayLink?
    #endif

    public init() {}

    public func wake() {
        wakeRequested = true
        if attached { setRunning(true) }
    }

    func start() {
        if attached { return }
        attached = true
        #if os(iOS)
        let link = CADisplayLink(target: LinkTarget(self), selector: #selector(LinkTarget.tick))
        link.preferredFrameRateRange = CAFrameRateRange(minimum: 80, maximum: 120, preferred: 120)
        link.add(to: .main, forMode: .common)
        self.link = link
        #endif
        setRunning(true)
    }

    func stop() {
        attached = false
        #if os(iOS)
        link?.invalidate()
        link = nil
        #endif
        setRunning(false)
    }

    func step(presentNanos: Int64) {
        guard isRunning else { return }
        wakeRequested = false
        let wantsNext = onFrame(presentNanos)
        frame &+= 1
        if attached { setRunning(wantsNext || wakeRequested) }
    }

    /// A frame committed before one refresh is on screen at the next, so a late callback moves the estimate by whole refreshes.
    nonisolated static func presentSeconds(timestamp: Double, target: Double, now: Double) -> Double {
        let period = target - timestamp
        if period <= 0 { return target }
        return timestamp + (max((now - timestamp) / period, 0).rounded(.down) + 2) * period
    }

    private func setRunning(_ running: Bool) {
        isRunning = running
        #if os(iOS)
        link?.isPaused = !running
        #endif
    }
}

#if os(iOS)
@MainActor
private final class LinkTarget: NSObject {
    private weak var clock: FrameClock?
    private weak var windowScene: UIWindowScene?

    init(_ clock: FrameClock) {
        self.clock = clock
    }

    @objc func tick(_ link: CADisplayLink) {
        guard let clock else { return link.invalidate() }
        clock.step(presentNanos: HostTime.nanos(systemEstimate() ?? FrameClock.presentSeconds(
            timestamp: link.timestamp, target: link.targetTimestamp, now: CACurrentMediaTime())))
    }

    private func systemEstimate() -> Double? {
        guard #available(iOS 18.0, *) else { return nil }
        if windowScene == nil {
            windowScene = UIApplication.shared.connectedScenes.lazy.compactMap { $0 as? UIWindowScene }.first { $0.activationState == .foregroundActive }
        }
        return windowScene.flatMap { UIUpdateInfo.current(for: $0)?.estimatedPresentationTime }
    }
}
#endif
