import Foundation
import Combine

public enum AppLanguage: String, CaseIterable, Sendable {
    case system
    case zhHant = "zh-Hant"
    case en

    public var code: String { rawValue }

    public static func fromCode(_ code: String?) -> AppLanguage {
        code.flatMap(AppLanguage.init(rawValue:)) ?? .system
    }
}

/// The language the app shows. `language` is never `.system`: it is the resolved one.
@MainActor
public final class Localizer: ObservableObject {
    public static let shared = Localizer()

    @Published public private(set) var choice: AppLanguage = .system
    private let preferredLanguages: () -> [String]

    public init(preferredLanguages: @escaping () -> [String] = { Locale.preferredLanguages }) {
        self.preferredLanguages = preferredLanguages
    }

    public var language: AppLanguage {
        if choice != .system { return choice }
        return preferredLanguages().first.map { $0 == "zh" || $0.hasPrefix("zh-") } == true ? .zhHant : .en
    }

    public var locale: Locale { Locale(identifier: language == .zhHant ? "zh-Hant-TW" : "en") }

    public func setLanguage(_ language: AppLanguage) { choice = language }

    public func text(_ key: StringKey, _ args: UiText.Arg...) -> String { text(UiText(key, args: args)) }

    public func text(_ text: UiText) -> String {
        let format = StringTable.lookup(text.key, language)
        if text.args.isEmpty { return format }
        let args: [any CVarArg] = text.args.map { arg in
            switch arg {
            case .string(let value): value as NSString
            case .int(let value): value
            case .text(let value): self.text(value) as NSString
            }
        }
        return String(format: format, locale: Locale(identifier: "en_US_POSIX"), arguments: args)
    }
}

enum StringTable {
    static let tables: [String: [String: String]] = {
        guard let url = Bundle.module.url(forResource: "strings", withExtension: "json"),
            let data = try? Data(contentsOf: url),
            let tables = try? JSONDecoder().decode([String: [String: String]].self, from: data)
        else { return [:] }
        return tables
    }()

    static func lookup(_ key: StringKey, _ language: AppLanguage) -> String {
        tables[language.code]?[key.rawValue] ?? tables[AppLanguage.en.code]?[key.rawValue] ?? key.rawValue
    }
}
