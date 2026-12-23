import Foundation
import RubatoCore

/// Preferences of this device. They are never part of a backup.
public final class DeviceStore: @unchecked Sendable {
    private enum Key {
        static let lastExport = "last_export_at"
        static let calibration = "calibration_v1"
        static let touchMax = "touch_max_fingers"
        static let touchAt = "touch_tested_at"
        static let refresh = "refresh_mode"
        static let tutorial = "tutorial_seen"
        static let model = "device_model"
    }

    private let defaults: UserDefaults

    /// `model` tells one kind of device from another: measurements that came along from a different one are dropped.
    public init(_ defaults: UserDefaults, model: String? = nil) {
        self.defaults = defaults
        guard let model else { return }
        if let known = defaults.string(forKey: Key.model), known != model {
            for key in [Key.calibration, Key.touchMax, Key.touchAt, Key.refresh, LibraryPrefs.touchWarnedKey] {
                defaults.removeObject(forKey: key)
            }
        }
        defaults.set(model, forKey: Key.model)
    }

    public func calibration() -> CalibrationTable { CalibrationTable.fromJson(defaults.string(forKey: Key.calibration)) }

    @discardableResult
    public func saveCalibration(
        _ device: OutputDevice, offsetMs: Int, by: String, atMillis: Int64? = nil
    ) -> CalibrationTable {
        let table = calibration().put(device, offsetMs: offsetMs, by: by, atMillis: atMillis ?? currentTimeMillis())
        defaults.set(table.toJson(), forKey: Key.calibration)
        return table
    }

    public func offsetFor(_ device: OutputDevice) -> Int { calibration().offsetFor(device) }

    public func calibrationEntry(_ device: OutputDevice) -> CalibrationEntry? { calibration().entryFor(device) }

    public var touchMaxFingers: Int? {
        guard defaults.object(forKey: Key.touchMax) != nil else { return nil }
        let value = defaults.integer(forKey: Key.touchMax)
        return (1...10).contains(value) ? value : nil
    }

    @discardableResult
    public func saveTouchMax(_ count: Int, atMillis: Int64? = nil) -> Int? {
        guard let value = normalizedTouchMax(count) else { return nil }
        defaults.set(value, forKey: Key.touchMax)
        defaults.set(atMillis ?? currentTimeMillis(), forKey: Key.touchAt)
        return value
    }

    public var refreshChoice: RefreshChoice {
        get { RefreshChoice.fromCode(defaults.string(forKey: Key.refresh)) }
        set { defaults.set(newValue.code, forKey: Key.refresh) }
    }

    public var tutorialSeen: Bool {
        get { defaults.bool(forKey: Key.tutorial) }
        set { defaults.set(newValue, forKey: Key.tutorial) }
    }

    public var lastExportAt: Int64? {
        get { (defaults.object(forKey: Key.lastExport) as? NSNumber)?.int64Value }
        set {
            if let newValue {
                defaults.set(newValue, forKey: Key.lastExport)
            } else {
                defaults.removeObject(forKey: Key.lastExport)
            }
        }
    }
}
