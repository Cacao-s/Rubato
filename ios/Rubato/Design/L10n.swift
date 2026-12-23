import RubatoKit

protocol TextArgument {
    var textArgument: UiText.Arg { get }
}

extension String: TextArgument {
    var textArgument: UiText.Arg { .string(self) }
}

extension Int: TextArgument {
    var textArgument: UiText.Arg { .int(self) }
}

@MainActor
func tr(_ key: StringKey, _ args: any TextArgument...) -> String {
    UiText(key, args: args.map(\.textArgument)).text()
}

