import RubatoRender
import SwiftUI

struct PanelGroup<Content: View>: View {
    @Environment(\.appTheme) private var theme
    @ViewBuilder let content: Content

    var body: some View {
        VStack(spacing: 0) { content }
        .padding(.horizontal, 16)
        .background(theme.panel, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}

struct Hairline: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.displayScale) private var displayScale

    var body: some View {
        theme.hairline.frame(height: 1 / displayScale)
    }
}

struct GroupTitle: View {
    @Environment(\.appTheme) private var theme
    let text: String

    init(_ text: String) { self.text = text }

    var body: some View {
        Text(text)
            .type(.secondary, weight: .medium)
            .foregroundStyle(theme.secondaryText)
            .padding(.leading, 16)
            .accessibilityAddTraits(.isHeader)
    }
}

struct PanelRow<Trailing: View>: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let title: String
    let detail: String?
    let detailLines: Int?
    @ViewBuilder let trailing: Trailing

    init(_ title: String, detail: String? = nil, detailLines: Int? = nil, @ViewBuilder trailing: () -> Trailing) {
        self.title = title
        self.detail = detail
        self.detailLines = detailLines
        self.trailing = trailing()
    }

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).type(.body).foregroundStyle(theme.text)
                if let detail {
                    Text(detail).type(.secondary).foregroundStyle(theme.secondaryText).lineLimit(detailLines)
                }
            }
            .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
            trailing
        }
        .padding(.vertical, 8)
        .frame(minHeight: layout.scaled(48))
    }
}

struct DisclosureRow: View {
    @Environment(\.appTheme) private var theme
    let title: String
    var detail: String?
    var detailLines: Int?
    let id: String
    var enabled = true
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            PanelRow(title, detail: detail, detailLines: detailLines) {
                Image(systemName: "chevron.forward")
                    .type(.secondary, weight: .semibold)
                    .foregroundStyle(theme.secondaryText)
                    .accessibilityHidden(true)
            }
        }
        .buttonStyle(PressableRowStyle(radius: 0))
        .disabled(!enabled)
        .accessibilityIdentifier(id)
    }
}

struct ActionRow: View {
    @Environment(\.appTheme) private var theme
    let title: String
    var detail: String?
    let systemImage: String
    let id: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            PanelRow(title, detail: detail) {
                Image(systemName: systemImage)
                    .type(.body, weight: .medium)
                    .foregroundStyle(theme.tint)
                    .accessibilityHidden(true)
            }
        }
        .buttonStyle(PressableRowStyle(radius: 0))
        .accessibilityIdentifier(id)
    }
}

struct ChoiceStrip<Value: Hashable>: View {
    struct Option: Identifiable {
        let value: Value
        let title: String
        let id: String
    }

    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Namespace private var namespace
    let options: [Option]
    let selection: Value
    let onSelect: (Value) -> Void

    var body: some View {
        HStack(spacing: 4) {
            ForEach(options) { option in
                let selected = option.value == selection
                Button { onSelect(option.value) } label: {
                    Text(option.title)
                        .type(.secondary, weight: selected ? .semibold : .medium)
                        .lineLimit(1)
                        .fixedSize()
                        .foregroundStyle(selected ? theme.onTint : theme.text)
                        .padding(.horizontal, 6)
                        .frame(maxWidth: .infinity, minHeight: layout.scaled(40))
                        .background {
                            if selected {
                                Capsule().fill(theme.tint).matchedGeometryEffect(id: "choice", in: namespace)
                            }
                        }
                        .contentShape(Rectangle().inset(by: -4))
                }
                .buttonStyle(.plain)
                .accessibilityShowsLargeContentViewer()
                .accessibilityAddTraits(selected ? .isSelected : [])
                .accessibilityIdentifier(option.id)
            }
        }
        .padding(4)
        .background(theme.control, in: Capsule())
        .dynamicTypeSize(...DynamicTypeSize.large)
        .animation(reduceMotion ? nil : .spring(response: 0.22, dampingFraction: 0.9), value: selection)
        .onChange(of: selection) { _ in Haptics.selection() }
    }
}
