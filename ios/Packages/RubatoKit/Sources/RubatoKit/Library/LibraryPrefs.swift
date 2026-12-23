import Foundation

public final class LibraryPrefs: @unchecked Sendable {
    static let touchWarnedKey = "touch_warned_v1"

    private struct Warned: Codable {
        let rev: Int
        let fingers: Int
    }

    private let defaults: UserDefaults

    public init(_ defaults: UserDefaults) { self.defaults = defaults }

    public var sort: ListSort {
        get { ListSort.fromCode(defaults.string(forKey: "list_sort")) }
        set { defaults.set(newValue.code, forKey: "list_sort") }
    }

    public var demoSeeded: Bool {
        get { defaults.bool(forKey: "demo_seeded") }
        set { defaults.set(newValue, forKey: "demo_seeded") }
    }

    public func wasWarned(_ gameId: String, chartRev: Int, fingers: Int) -> Bool {
        guard let entry = readWarned()[gameId] else { return false }
        return entry.rev == chartRev && entry.fingers == fingers
    }

    public func markWarned(_ gameId: String, chartRev: Int, fingers: Int) {
        var all = readWarned()
        all[gameId] = Warned(rev: chartRev, fingers: fingers)
        write(all)
    }

    public func forgetWarned(_ gameId: String) {
        var all = readWarned()
        if all.removeValue(forKey: gameId) != nil { write(all) }
    }

    private func readWarned() -> [String: Warned] {
        guard let text = defaults.string(forKey: Self.touchWarnedKey) else { return [:] }
        return (try? JSONDecoder().decode([String: Warned].self, from: Data(text.utf8))) ?? [:]
    }

    private func write(_ all: [String: Warned]) {
        guard let data = try? JSONEncoder().encode(all) else { return }
        defaults.set(String(decoding: data, as: UTF8.self), forKey: Self.touchWarnedKey)
    }
}
