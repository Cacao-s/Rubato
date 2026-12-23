import Foundation
import RubatoCore

/// `1:30`
public func minuteSecond(_ ms: Int64) -> String {
    String(format: "%lld:%02lld", ms / 60_000, ms / 1000 % 60)
}

extension StringProtocol {
    func droppingExtension() -> String {
        guard let dot = lastIndex(of: ".") else { return String(self) }
        return String(self[..<dot])
    }

    var isBlank: Bool { allSatisfy(\.isWhitespace) }
}

extension String {
    var nilIfBlank: String? { isBlank ? nil : self }

    func equalsIgnoringCase(_ other: String) -> Bool {
        trimmingCharacters(in: .whitespacesAndNewlines).compare(
            other.trimmingCharacters(in: .whitespacesAndNewlines), options: .caseInsensitive) == .orderedSame
    }
}

func currentTimeMillis() -> Int64 { Int64((Date().timeIntervalSince1970 * 1000).rounded(.down)) }

func floorDiv(_ a: Int64, _ b: Int64) -> Int64 { (a - floorMod(a, b)) / b }
