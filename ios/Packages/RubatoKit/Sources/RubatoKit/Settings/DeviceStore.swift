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
        static let installation = "installation_id"
        static let autoBackup = "auto_backup"
        static let autoBackupAt = "auto_backup_at"
        static let autoBackupCounter = "auto_backup_counter"
    }

    private let defaults: UserDefaults

    /// `model` tells one kind of device from another: measurements that came along from a different one are dropped.
    public init(_ defaults: UserDefaults, model: String? = nil) {
        self.defaults = defaults
        guard let model else { return }
        if let known = defaults.string(forKey: Key.model), known != model {
            for key in [Key.calibration, Key.touchMax, Key.touchAt, Key.refresh, LibraryPrefs.touchWarnedKey, Key.installation, Key.autoBackupAt] {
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

    /// Tells the backups of two devices apart. Another device that got a copy of the preferences makes its own.
    var installation: String {
        if let known = defaults.string(forKey: Key.installation) { return known }
        let new = String(UUID().uuidString.prefix(8)).lowercased()
        defaults.set(new, forKey: Key.installation)
        return new
    }

    var autoBackupOn: Bool {
        get { defaults.object(forKey: Key.autoBackup) as? Bool ?? true }
        set { defaults.set(newValue, forKey: Key.autoBackup) }
    }

    /// `counter` is `RubatoDb.changeCounter()` at that moment.
    var lastAutoBackup: (atMs: Int64, counter: UInt32?)? {
        get {
            guard let at = defaults.object(forKey: Key.autoBackupAt) as? NSNumber else { return nil }
            return (at.int64Value, (defaults.object(forKey: Key.autoBackupCounter) as? NSNumber)?.uint32Value)
        }
        set {
            defaults.set(newValue?.atMs, forKey: Key.autoBackupAt)
            defaults.set(newValue?.counter, forKey: Key.autoBackupCounter)
        }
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
