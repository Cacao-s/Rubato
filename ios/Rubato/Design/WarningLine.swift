import RubatoRender
import SwiftUI

struct WarningLine: View {
    @Environment(\.appTheme) private var theme
    let text: String

    init(_ text: String) { self.text = text }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 8) {
            Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(theme.warning).accessibilityHidden(true)
            Text(text).foregroundStyle(theme.text).fixedSize(horizontal: false, vertical: true)
        }
        .type(.secondary, weight: .medium)
        .accessibilityElement(children: .combine)
    }
}
