import Foundation

/// A result message at the bottom of a screen. Identity matters: dismissing an old one never hides a newer one.
public final class Notice: Identifiable, Sendable {
    public let text: UiText
    public let problem: Bool
    public let detail: String?

    public init(_ text: UiText, problem: Bool, detail: String? = nil) {
        self.text = text
        self.problem = problem
        self.detail = detail
    }

    @MainActor public func message() -> String {
        text.text() + (detail.map { "（\($0)）" } ?? "")
    }
}

public enum NoticeDuration {
    public static let minMs: Int64 = 4_000
    public static let maxMs: Int64 = 10_000
    private static let baseMs: Int64 = 1_000
    private static let ideographMs: Int64 = 140
    private static let otherMs: Int64 = 45

    public static func millis(_ text: String) -> Int64 {
        var total = baseMs
        for scalar in text.unicodeScalars { total += scalar.properties.isIdeographic ? ideographMs : otherMs }
        return min(max(total, minMs), maxMs)
    }
}
