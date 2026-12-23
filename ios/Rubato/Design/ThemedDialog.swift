import RubatoRender
import SwiftUI

struct ThemedDialog<Content: View, Actions: View>: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let title: String
    let id: String
    let onDismiss: () -> Void
    @ViewBuilder let content: Content
    @ViewBuilder let actions: Actions

    var body: some View {
        ZStack {
            Color.black.opacity(theme.bright ? 0.35 : 0.55)
                .padding(-40)
                .ignoresSafeArea()
                .onTapGesture(perform: onDismiss)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 14) {
                FadingScroll(hugs: true) { message }
                Fitting(alignment: .trailing) {
                    HStack(spacing: 10) { actions }
                } narrow: {
                    VStack(spacing: 8) { actions }.environment(\.expandsButtons, true)
                }
            }
            .padding(20)
            .frame(maxWidth: 480 * layout.scale)
            .background {
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .fill(theme.floating)
                    .shadow(color: .black.opacity(0.28), radius: 28, y: 12)
            }
            .padding(16)
            .accessibilityElement(children: .contain)
            .accessibilityAddTraits(.isModal)
            .accessibilityAction(.escape, onDismiss)
            .accessibilityIdentifier(id)
        }
    }

    private var message: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title)
                .type(.heading)
                .foregroundStyle(theme.text)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            content
                .type(.body)
                .foregroundStyle(theme.secondaryText)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

extension View {
    func dialogTransition(_ reduceMotion: Bool) -> some View {
        transition(reduceMotion ? .opacity : .asymmetric(insertion: .opacity.combined(with: .scale(scale: 0.96)), removal: .opacity))
    }
}
