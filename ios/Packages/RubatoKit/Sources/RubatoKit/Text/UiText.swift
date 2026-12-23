import Foundation

/// A string key plus its arguments, translated when it is shown.
public struct UiText: Equatable, Sendable {
    public enum Arg: Equatable, Sendable, ExpressibleByStringLiteral, ExpressibleByIntegerLiteral {
        case string(String)
        case int(Int)
        case text(UiText)

        public init(stringLiteral value: String) { self = .string(value) }
        public init(integerLiteral value: Int) { self = .int(value) }
    }

    public let key: StringKey
    public let args: [Arg]

    public init(_ key: StringKey, _ args: Arg...) {
        self.key = key
        self.args = args
    }

    public init(_ key: StringKey, args: [Arg]) {
        self.key = key
        self.args = args
    }

    /// The text in the language the app shows now. Reading it in a SwiftUI body tracks language changes.
    @MainActor public func text() -> String { Localizer.shared.text(self) }
}

extension StringKey {
    /// ```swift
    /// Text(StringKey.s1_add.text())
    /// Text(StringKey.common_difficulty.text(.int(41)))
    /// ```
    @MainActor public func text(_ args: UiText.Arg...) -> String {
        Localizer.shared.text(UiText(self, args: args))
    }
}
