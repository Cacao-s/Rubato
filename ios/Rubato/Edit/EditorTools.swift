import RubatoEditing
import RubatoKit
import RubatoRender
import SwiftUI

enum ToolForm {
    case column, rail, strip
}

struct ModePicker: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Namespace private var namespace
    @ObservedObject var controller: EditorController
    let form: ToolForm

    var body: some View {
        Group {
            if form == .strip {
                HStack(spacing: 4) { options }
            } else {
                VStack(spacing: 4) { options }
            }
        }
        .padding(4)
        .background(theme.control, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        .animation(reduceMotion ? nil : .spring(response: 0.22, dampingFraction: 0.9), value: controller.mode)
        .onChange(of: controller.mode) { _ in Haptics.selection() }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(tr(.s8_mode))
    }

    @ViewBuilder
    private var options: some View {
        option(.add, .s8_mode_add, "plus", id: "s8.mode.add")
        option(.remove, .s8_mode_remove, "minus", id: "s8.mode.remove")
    }

    private func option(_ mode: RubatoKit.EditMode, _ title: StringKey, _ symbol: String, id: String) -> some View {
        let selected = controller.mode == mode
        return Button { controller.mode = mode } label: {
            ToolLabel(title: tr(title), symbol: symbol, value: nil, form: form, menu: false)
                .foregroundStyle(selected ? theme.onTint : theme.text)
                .background {
                    if selected {
                        RoundedRectangle(cornerRadius: 14, style: .continuous).fill(theme.tint).matchedGeometryEffect(id: "mode", in: namespace)
                    }
                }
                .contentShape(Rectangle().inset(by: -2))
        }
        .buttonStyle(.plain)
        .accessibilityLabel(tr(title))
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier(id)
    }
}

struct PlaybackTools: View {
    private static let snaps: [SnapDivision] = [.half, .quarter, .third, .off]
    private static let speeds: [Float] = [1, 0.75, 0.5]

    @ObservedObject var controller: EditorController
    let form: ToolForm

    var body: some View {
        Menu {
            Picker(tr(.s8_snap), selection: $controller.snap) {
                ForEach(Self.snaps, id: \.self) { Text(tr($0.label)).tag($0) }
            }
        } label: {
            ToolTile { ToolLabel(title: tr(.s8_snap), symbol: nil, value: tr(controller.snap.label), form: form, menu: true) }
        }
        .accessibilityLabel(tr(.s8_snap))
        .accessibilityValue(tr(controller.snap.label))
        .accessibilityIdentifier("s8.snap")
        Menu {
            Picker(tr(.s8_speed), selection: Binding(get: { controller.speed }, set: controller.changeSpeed)) {
                ForEach(Self.speeds, id: \.self) { Text(Self.name($0)).tag($0) }
            }
        } label: {
            ToolTile { ToolLabel(title: tr(.s8_speed), symbol: nil, value: Self.name(controller.speed), form: form, menu: true) }
        }
        .accessibilityLabel(tr(.s8_speed))
        .accessibilityValue(Self.name(controller.speed))
        .accessibilityIdentifier("s8.speed")
        Button(action: controller.requestTrial) {
            ToolTile { ToolLabel(title: tr(.s8_trial), symbol: "gamecontroller.fill", value: nil, form: form, menu: false) }
        }
        .buttonStyle(PressScale())
        .opacity(controller.songState.isLoading ? 0.5 : 1)
        .accessibilityLabel(tr(.s8_trial))
        .accessibilityIdentifier("s8.trial")
    }

    private static func name(_ speed: Float) -> String { "\(speed.formatted())×" }
}

struct NoteTotals: View {
    @Environment(\.appTheme) private var theme
    let auto: Int
    let manual: Int
    let form: ToolForm

    var body: some View {
        VStack(alignment: form == .column ? .leading : .center, spacing: 1) {
            Text(tr(.s8_points_auto, auto))
            Text(tr(.s8_points_manual, manual))
        }
        .type(.caption)
        .monospacedDigit()
        .lineLimit(1)
        .minimumScaleFactor(0.8)
        .foregroundStyle(theme.secondaryText)
        .padding(.horizontal, form == .column ? 12 : 0)
        .frame(maxWidth: form == .strip ? nil : .infinity, alignment: form == .column ? .leading : .center)
        .accessibilityElement(children: .combine)
        .accessibilityLabel("\(tr(.s8_points)), \(tr(.s8_points_auto, auto)), \(tr(.s8_points_manual, manual))")
        .accessibilityIdentifier("s8.points")
    }
}

struct ColumnHints: View {
    @Environment(\.appTheme) private var theme
    let mode: RubatoKit.EditMode

    var body: some View {
        VStack(alignment: .leading, spacing: mode == .add ? 4 : 0) {
            ForEach(mode.hints, id: \.self) { Text(breaksAtEquals($0)).fixedSize(horizontal: false, vertical: true) }
        }
        .type(.caption)
        .foregroundStyle(theme.secondaryText)
        .padding(.horizontal, 6)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func breaksAtEquals(_ hint: String) -> String {
        let sides = hint.components(separatedBy: " = ")
        return sides.count == 2 ? sides.map { $0.replacingOccurrences(of: " ", with: "\u{A0}") }.joined(separator: "\u{A0}= ") : hint
    }
}

private struct ToolLabel: View {
    @Environment(\.layout) private var layout
    let title: String
    let symbol: String?
    let value: String?
    let form: ToolForm
    let menu: Bool

    var body: some View {
        content
            .lineLimit(1)
            .minimumScaleFactor(0.75)
            .frame(maxWidth: .infinity, minHeight: layout.scaled(form == .rail ? 52 : 44), alignment: form == .column ? .leading : .center)
    }

    @ViewBuilder
    private var content: some View {
        if form == .rail {
            VStack(spacing: 2) {
                if let symbol {
                    Image(systemName: symbol).type(.body, weight: .semibold).frame(height: layout.scaled(20))
                } else if let value {
                    Text(value).type(.body, weight: .semibold).monospacedDigit()
                }
                Text(title).type(.caption, weight: .medium)
            }
            .padding(.horizontal, 4)
        } else if let value {
            HStack(spacing: 4) {
                VStack(alignment: .leading, spacing: 0) {
                    Text(title).type(.caption).opacity(0.75)
                    Text(value).type(.secondary, weight: .semibold).monospacedDigit()
                }
                if form == .column { Spacer(minLength: 0) }
                if menu { Image(systemName: "chevron.up.chevron.down").type(.caption, weight: .semibold).opacity(0.6) }
            }
            .padding(.horizontal, 12)
        } else {
            HStack(spacing: 6) {
                if let symbol { Image(systemName: symbol).imageScale(.small).frame(width: layout.scaled(18)) }
                Text(title)
            }
            .type(.secondary, weight: .semibold)
            .padding(.horizontal, 10)
        }
    }
}

private struct ToolTile<Content: View>: View {
    @Environment(\.appTheme) private var theme
    @ViewBuilder let content: Content

    var body: some View {
        content
            .foregroundStyle(theme.text)
            .background(theme.control, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .hoverEffect(.highlight)
    }
}

private struct PressScale: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.96 : 1)
            .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
    }
}

extension SongState {
    var isLoading: Bool {
        if case .loading = self { return true }
        return false
    }
}
