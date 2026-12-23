import RubatoKit
import RubatoRender
import SwiftUI

struct EditorPanelCard<Content: View>: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let id: String
    let onDismiss: () -> Void
    @ViewBuilder let content: Content

    var body: some View {
        content
            .padding(.horizontal, layout.stacked ? 16 : 20)
            .padding(.top, layout.roomy ? 16 : 8)
            .padding(.bottom, layout.roomy ? 20 : 11)
            .frame(maxWidth: 840 * layout.scale)
            .background {
                RoundedRectangle(cornerRadius: 28, style: .continuous).fill(theme.floating).shadow(color: .black.opacity(0.24), radius: 24, y: 6)
            }
            .accessibilityElement(children: .contain)
            .accessibilityAddTraits(.isModal)
            .accessibilityAction(.escape, onDismiss)
            .accessibilityIdentifier(id)
    }
}

struct DensityPanel: View {
    private static let range = 0.5...2.0

    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @ObservedObject var controller: EditorController

    private var value: Double { controller.state.chart.density.value }

    var body: some View {
        EditorPanelCard(id: "s30", onDismiss: controller.closePanel) {
            VStack(alignment: .leading, spacing: layout.roomy ? 14 : 2) {
                if layout.stacked {
                    HStack(spacing: 8) {
                        title
                        Spacer(minLength: 0)
                        done
                    }
                    note
                } else {
                    HStack(spacing: 10) {
                        title
                        note.frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 6)
                        reset
                        done
                    }
                }
                HStack(spacing: 12) {
                    Text(tr(.s30_less)).accessibilityHidden(true)
                    slider
                    Text(tr(.s30_more)).accessibilityHidden(true)
                    Text(tr(.s30_current, Self.text(value)))
                        .monospacedDigit()
                        .foregroundStyle(theme.text)
                        .fixedSize()
                        .accessibilityHidden(true)
                        .accessibilityIdentifier("s30.current")
                }
                .type(.secondary, weight: .medium)
                .foregroundStyle(theme.secondaryText)
                if layout.stacked {
                    VStack(alignment: .leading, spacing: 4) { results }
                    reset
                } else {
                    HStack(spacing: 24) { results }
                }
            }
        }
    }

    private var title: some View {
        Text(tr(.s30_title)).type(.heading).foregroundStyle(theme.text).fixedSize().accessibilityAddTraits(.isHeader)
    }

    private var note: some View {
        Text(tr(controller.densityMaxedOut ? .s30_maxed_out : .s30_hint))
            .type(.caption, weight: controller.densityMaxedOut ? .semibold : .regular)
            .foregroundStyle(controller.densityMaxedOut ? theme.text : theme.secondaryText)
            .lineLimit(4)
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityIdentifier("s30.note")
    }

    private var reset: some View {
        Button(tr(.s30_reset), action: controller.densityReset)
            .buttonStyle(.themed(.secondary, expands: layout.stacked))
            .fixedSize(horizontal: !layout.stacked, vertical: false)
            .disabled(value == 1)
            .accessibilityHint(tr(.s30_reset_hint))
            .accessibilityIdentifier("s30.reset")
    }

    private var done: some View {
        Button(tr(.s30_done), action: controller.closePanel)
            .buttonStyle(.themed(.primary))
            .fixedSize()
            .keyboardShortcut(.defaultAction)
            .accessibilityIdentifier("s30.done")
    }

    private var slider: some View {
        Slider(
            value: Binding(get: { value }, set: { controller.densityChanged(($0 * 10).rounded() / 10) }), in: Self.range, step: 0.1,
            onEditingChanged: { if !$0 { controller.densityReleased() } }
        )
        .tint(theme.tint)
        .frame(height: layout.scaled(layout.roomy ? 44 : 36))
        .onChange(of: value) { _ in Haptics.selection() }
        .accessibilityLabel(tr(.s30_title))
        .accessibilityValue(tr(.s30_current, Self.text(value)))
        .accessibilityIdentifier("s30.slider")
    }

    @ViewBuilder
    private var results: some View {
        Group {
            Text(tr(.s30_auto_count, controller.densityBeforeAuto, controller.state.autoCount)).accessibilityIdentifier("s30.auto")
            Text(tr(.s30_manual_count, controller.state.manualCount)).accessibilityIdentifier("s30.manual")
            Text(tr(.s30_difficulty, controller.densityBeforeDifficulty, controller.state.difficulty)).accessibilityIdentifier("s30.difficulty")
        }
        .type(.secondary)
        .monospacedDigit()
        .foregroundStyle(theme.text)
        .lineLimit(1)
        .minimumScaleFactor(0.8)
    }

    private static func text(_ value: Double) -> String { String(format: "%.1f", value) }
}
