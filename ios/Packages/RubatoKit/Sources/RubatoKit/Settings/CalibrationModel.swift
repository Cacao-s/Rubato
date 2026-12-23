import Combine
import RubatoCore

public enum CalibrationError: Sendable {
    case scattered
    case silent
    case deviceChanged
    case interrupted

    public var message: StringKey {
        switch self {
        case .scattered: .calibration_error_scattered
        case .silent: .calibration_error_silent
        case .deviceChanged: .calibration_error_device_changed
        case .interrupted: .calibration_error_interrupted
        }
    }
}

public enum CalibrationPhase: Equatable, Sendable {
    case idle(CalibrationError?)
    case running
    case measured(offsetMs: Int)
}

/// One visit to S10. Call `release()` when the screen goes away.
@MainActor
public final class CalibrationModel: ObservableObject {
    @Published public private(set) var phase = CalibrationPhase.idle(nil)
    @Published public private(set) var tapCount = 0
    @Published public private(set) var device: OutputDevice?

    public let settings: SettingsState
    private let audio: any AudioSystem
    private let pollNanos: UInt64
    private var tapsMs: [Double] = []
    private var run: (any CalibrationAudio)?
    private var watcher: Task<Void, Never>?

    init(settings: SettingsState, audio: any AudioSystem, pollNanos: UInt64 = 100_000_000) {
        self.settings = settings
        self.audio = audio
        self.pollNanos = pollNanos
        settings.refreshOutput()
        device = settings.output
    }

    /// What is stored for the current device.
    public var entry: CalibrationEntry? { device.flatMap(settings.calibrationEntry) }

    /// The value shown next to the fine tune buttons.
    public var offsetMs: Int { entry?.offsetMs ?? device.map { DefaultLatency.forKind($0.kind) } ?? 0 }

    public func begin() {
        settings.refreshOutput()
        device = settings.output
        clearTaps()
        if audio.isSilent {
            phase = .idle(.silent)
            return
        }
        let started = audio.calibration { [weak self] interruption in
            let changed = interruption.reason == .outputChanged || interruption.reason == .becomingNoisy
            self?.abort(changed ? .deviceChanged : .interrupted)
        }
        guard started.start() else {
            started.release()
            phase = .idle(.interrupted)
            return
        }
        run = started
        phase = .running
        watcher = Task { [weak self, pollNanos] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: pollNanos)
                guard let self, let run = self.run else { return }
                if run.isClockLocked, run.songTimeMs(HostClock.now()) > Double(CalibrationTrack.lengthUs) / 1000 {
                    self.finish()
                    return
                }
            }
        }
    }

    /// A finger went down at a `HostClock` time.
    public func tap(atNanos nanos: Int64) {
        guard let run, run.isClockLocked, tapCount < CalibrationParams.tapCount else { return }
        tapsMs.append(run.songTimeMs(nanos))
        tapCount = tapsMs.count
        if tapCount >= CalibrationParams.tapCount { finish() }
    }

    public func retry() {
        clearTaps()
        phase = .idle(nil)
    }

    /// Stores the measured value.
    public func save() {
        guard case .measured(let offsetMs) = phase, let device else { return }
        objectWillChange.send()
        settings.saveCalibration(device, offsetMs: offsetMs, by: CalibrationEntry.byTap)
    }

    public func adjust(steps: Int) {
        guard let device else { return }
        objectWillChange.send()
        settings.saveCalibration(device, offsetMs: stepOffset(offsetMs, steps: steps), by: CalibrationEntry.byManual)
    }

    public func onHostPaused() {
        if run != nil { abort(.interrupted) }
    }

    /// Stops a running measurement without keeping it.
    public func cancel() { abort(nil) }

    public func release() { stop() }

    private func abort(_ error: CalibrationError?) {
        stop()
        clearTaps()
        phase = .idle(error)
        settings.refreshOutput()
        device = settings.output
    }

    private func finish() {
        guard run != nil else { return }
        stop()
        switch estimateOffset(matchTapsToBeats(tapsMs, CalibrationTrack.beatTimesMs)) {
        case .success(let offsetMs, _): phase = .measured(offsetMs: offsetMs)
        default: abort(.scattered)
        }
    }

    private func stop() {
        watcher?.cancel()
        watcher = nil
        run?.release()
        run = nil
    }

    private func clearTaps() {
        tapsMs = []
        tapCount = 0
    }
}
