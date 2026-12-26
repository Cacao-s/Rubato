#if os(iOS)
    import CoreHaptics
    import UIKit
#endif

/// The short vibrations that go with the hit sounds.
@MainActor
public protocol HitVibration: AnyObject {
    /// Wakes the hardware up, so the next vibration is not late.
    func prepare()
    /// `soft` is a following point of a line, everything else is a press.
    func hit(soft: Bool)
}

#if os(iOS)
    @MainActor
    final class LiveVibration: HitVibration {
        private let press = UIImpactFeedbackGenerator(style: .rigid)
        private let point = UIImpactFeedbackGenerator(style: .light)

        /// Nil when the device cannot vibrate, like every iPad.
        static func ifSupported() -> LiveVibration? {
            #if targetEnvironment(simulator)
                return UIDevice.current.userInterfaceIdiom == .phone ? LiveVibration() : nil
            #else
                return CHHapticEngine.capabilitiesForHardware().supportsHaptics ? LiveVibration() : nil
            #endif
        }

        func prepare() {
            press.prepare()
            point.prepare()
        }

        func hit(soft: Bool) {
            let generator = soft ? point : press
            generator.impactOccurred()
            generator.prepare()
        }
    }
#endif
