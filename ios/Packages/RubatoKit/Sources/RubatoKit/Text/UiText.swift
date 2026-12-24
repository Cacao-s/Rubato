import Foundation
import RubatoCore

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

/// What the app calls an output: its kind, and its name unless it is the built-in speaker.
public func outputName(_ device: OutputDevice?) -> UiText {
    guard let device else { return UiText(.output_unknown) }
    let kind =
        switch device.kind {
        case .speaker: UiText(.output_speaker)
        case .wired: UiText(.output_wired)
        case .bluetooth: UiText(.output_bluetooth)
        case .usb: UiText(.output_usb)
        case .other: UiText(.output_other)
        }
    if device.kind == .speaker || device.name.isEmpty { return kind }
    return UiText(.output_named, .text(kind), .string(device.name))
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
