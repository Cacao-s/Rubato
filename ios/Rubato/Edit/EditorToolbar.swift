import RubatoKit
import RubatoRender
import SwiftUI

struct EditorToolbar: View {
    @Environment(\.appTheme) private var theme
    @ObservedObject var controller: EditorController
    let twoRows: Bool
    let spacing: CGFloat
    let locked: Bool
    let keys: Bool

    var body: some View {
        if twoRows {
            VStack(spacing: spacing) {
                HStack(spacing: 8) {
                    back
                    title
                    save
                }
                HStack(spacing: 8) {
                    history
                    Spacer(minLength: 0)
                    panels
                }
            }
        } else {
            HStack(spacing: 8) {
                back
                title
                history
                panels.padding(.leading, 4)
                save.padding(.leading, 4)
            }
        }
    }

    private var back: some View {
        Button(action: controller.requestExit) {
            Label(tr(.s2_back), systemImage: "chevron.backward")
        }
        .buttonStyle(.bareIcon)
        .shortcut(.escape, [], when: keys)
        .padding(.leading, -12)
        .accessibilityIdentifier("s8.back")
    }

    private var title: some View {
        let delta = controller.difficultyDelta
        let difficulty = controller.state.difficulty
        return VStack(alignment: .leading, spacing: 1) {
            Text(controller.displayTitle())
                .type(.secondary, weight: .semibold)
                .foregroundStyle(theme.text)
                .truncationMode(.tail)
            Text(delta == 0 ? tr(.common_difficulty, difficulty) : tr(.s8_difficulty, difficulty, formatOffset(delta)))
                .type(.caption, weight: .medium)
                .monospacedDigit()
                .foregroundStyle(theme.secondaryText)
                .accessibilityIdentifier("s8.difficulty")
        }
        .lineLimit(1)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }

    @ViewBuilder
    private var history: some View {
        Button(action: controller.undo) { Label(tr(.s8_undo), systemImage: "arrow.uturn.backward") }
            .buttonStyle(.icon)
            .shortcut("z", when: keys && !locked)
            .disabled(locked || !controller.canUndo)
            .accessibilityIdentifier("s8.undo")
        Button(action: controller.redo) { Label(tr(.s8_redo), systemImage: "arrow.uturn.forward") }
            .buttonStyle(.icon)
            .shortcut("z", [.command, .shift], when: keys && !locked)
            .disabled(locked || !controller.canRedo)
            .accessibilityIdentifier("s8.redo")
    }

    @ViewBuilder
    private var panels: some View {
        Button(tr(.s8_range), action: controller.openRange)
            .buttonStyle(.themed(.secondary))
            .disabled(locked)
            .accessibilityIdentifier("s8.range")
        Button(tr(.s8_density), action: controller.openDensity)
            .buttonStyle(.themed(.secondary))
            .disabled(locked)
            .accessibilityIdentifier("s8.density")
    }

    private var save: some View {
        Button(tr(.s8_save)) { controller.save() }
            .buttonStyle(.themed(.primary))
            .shortcut("s", when: keys && !locked)
            .disabled(locked || !controller.isDirty)
            .accessibilityIdentifier("s8.save")
    }
}

extension View {
    @ViewBuilder
    func shortcut(_ key: KeyEquivalent, _ modifiers: EventModifiers = .command, when active: Bool) -> some View {
        if active { keyboardShortcut(key, modifiers: modifiers) } else { self }
    }
}
