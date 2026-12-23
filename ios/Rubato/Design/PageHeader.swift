import RubatoKit
import RubatoRender
import SwiftUI

struct PageHeader<Trailing: View>: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let title: String
    let id: String
    let onBack: (() -> Void)?
    let swipesBack: Bool
    @ViewBuilder let trailing: Trailing

    init(
        _ title: String, id: String, onBack: (() -> Void)?, swipesBack: Bool = true,
        @ViewBuilder trailing: () -> Trailing = { EmptyView() }
    ) {
        self.title = title
        self.id = id
        self.onBack = onBack
        self.swipesBack = swipesBack
        self.trailing = trailing()
    }

    var body: some View {
        HStack(spacing: 2) {
            if let onBack {
                Button(action: onBack) {
                    Label(tr(.s2_back), systemImage: "chevron.backward")
                }
                .buttonStyle(.bareIcon)
                .padding(.leading, -14)
                .accessibilityIdentifier("\(id).back")
                .keyboardShortcut(.cancelAction)
            }
            Text(title)
                .type(.title)
                .foregroundStyle(theme.text)
                .lineLimit(layout.stacked ? 4 : 2)
                .minimumScaleFactor(0.8)
                .allowsHitTesting(false)
                .accessibilityAddTraits(.isHeader)
            Spacer(minLength: 12)
            trailing
        }
        .frame(minHeight: 44)
        .edgeSwipeBack(swipesBack ? onBack : nil)
    }
}
