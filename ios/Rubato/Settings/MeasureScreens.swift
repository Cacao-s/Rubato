import RubatoKit
import SwiftUI

struct CalibrationScreen: View {
    @StateObject private var calibration: CalibrationModel
    let fromStart: Bool
    let onDone: () -> Void
    let onSkip: (() -> Void)?

    init(model: AppModel, fromStart: Bool, onDone: @escaping () -> Void, onSkip: (() -> Void)?) {
        _calibration = StateObject(wrappedValue: model.makeCalibration())
        self.fromStart = fromStart
        self.onDone = onDone
        self.onSkip = onSkip
    }

    var body: some View {
        CalibrationView(
            phase: calibration.phase, tapCount: calibration.tapCount, device: calibration.device, savedMs: calibration.entry?.offsetMs,
            offsetMs: calibration.offsetMs, fromStart: fromStart, onBegin: calibration.begin,
            onTap: { calibration.tap(atNanos: HostClock.nanos(fromTimestamp: $0)) }, onRetry: calibration.retry,
            onSave: {
                calibration.save()
                onDone()
            }, onAdjust: calibration.adjust, onSkip: onSkip, onBack: onDone
        )
        .onDisappear(perform: calibration.release)
    }
}

struct TouchTestScreen: View {
    @State private var previous: Int?
    let settings: SettingsState
    let onDone: () -> Void

    init(settings: SettingsState, onDone: @escaping () -> Void) {
        _previous = State(initialValue: settings.touchMax)
        self.settings = settings
        self.onDone = onDone
    }

    var body: some View {
        TouchTestView(
            previous: previous,
            onSave: {
                settings.saveTouchMax($0)
                onDone()
            }, onBack: onDone)
    }
}
