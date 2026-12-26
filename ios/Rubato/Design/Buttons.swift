import RubatoRender
import SwiftUI

enum ButtonKind {
    case primary, secondary, plain, destructive
}

struct ThemedButtonStyle: ButtonStyle {
    var kind: ButtonKind
    var expands = false

    func makeBody(configuration: Configuration) -> some View {
        ThemedButtonBody(configuration: configuration, kind: kind, expands: expands)
    }
}

private struct ExpandsButtonsKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    var expandsButtons: Bool {
        get { self[ExpandsButtonsKey.self] }
        set { self[ExpandsButtonsKey.self] = newValue }
    }
}

private struct ThemedButtonBody: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.expandsButtons) private var expandsButtons
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.layout) private var layout
    let configuration: ButtonStyleConfiguration
    let kind: ButtonKind
    let expands: Bool

    var body: some View {
        configuration.label
            .labelStyle(ButtonLabelStyle())
            .type(.body, weight: kind == .primary ? .semibold : .medium)
            .lineLimit(wraps ? 2 : 1)
            .minimumScaleFactor(0.75)
            .multilineTextAlignment(.center)
            .padding(.horizontal, kind == .plain ? 10 : tight ? 12 : 18)
            .padding(.vertical, wraps ? 6 : 0)
            .frame(maxWidth: expands || expandsButtons ? .infinity : nil, minHeight: layout.scaled(44))
            .foregroundStyle(foreground)
            .background(background, in: Capsule())
            .contentShape(Capsule())
            .hoverEffect(.highlight)
            .opacity(isEnabled ? 1 : 0.4)
            .scaleEffect(configuration.isPressed ? 0.96 : 1)
            .brightness(configuration.isPressed && kind == .primary ? -0.06 : 0)
            .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
            .onChange(of: configuration.isPressed) { if $0 { UiSound.button.play() } }
    }

    private var tight: Bool { layout.width < 360 || (!layout.roomy && dynamicTypeSize > .xLarge) }

    private var wraps: Bool { layout.width < 360 && (expands || expandsButtons) }

    private var foreground: Color {
        switch kind {
        case .primary: theme.onTint
        case .secondary: theme.text
        case .plain: theme.tint
        case .destructive: theme.warning
        }
    }

    private var background: Color {
        switch kind {
        case .primary: theme.tint
        case .secondary: theme.control
        case .destructive: theme.warning.opacity(0.1)
        case .plain: configuration.isPressed ? theme.control : .clear
        }
    }
}

private struct ButtonLabelStyle: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 6) {
            configuration.icon.imageScale(.small).accessibilityHidden(true)
            configuration.title
        }
        .padding(.leading, -3)
    }
}

extension ButtonStyle where Self == ThemedButtonStyle {
    static func themed(_ kind: ButtonKind, expands: Bool = false) -> ThemedButtonStyle {
        ThemedButtonStyle(kind: kind, expands: expands)
    }
}

struct IconButtonStyle: ButtonStyle {
    var filled = true
    var height: CGFloat?
    var onPress: (Bool) -> Void = { _ in }

    func makeBody(configuration: Configuration) -> some View {
        IconButtonBody(configuration: configuration, filled: filled, height: height).onChange(of: configuration.isPressed, perform: onPress)
    }
}

private struct IconButtonBody: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.layout) private var layout
    let configuration: ButtonStyleConfiguration
    let filled: Bool
    let height: CGFloat?

    var body: some View {
        configuration.label
            .labelStyle(.iconOnly)
            .type(.body, weight: .semibold)
            .frame(width: layout.scaled(44), height: height ?? layout.scaled(44))
            .foregroundStyle(theme.text)
            .background(filled || configuration.isPressed ? theme.control : .clear, in: Capsule())
            .contentShape(Capsule())
            .hoverEffect(.highlight)
            .opacity(isEnabled ? 1 : 0.4)
            .scaleEffect(configuration.isPressed ? 0.96 : 1)
            .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
            .onChange(of: configuration.isPressed) { if $0 { UiSound.button.play() } }
    }
}

extension ButtonStyle where Self == IconButtonStyle {
    static var icon: IconButtonStyle { IconButtonStyle() }
    static var bareIcon: IconButtonStyle { IconButtonStyle(filled: false) }
    static func bareIcon(height: CGFloat) -> IconButtonStyle { IconButtonStyle(filled: false, height: height) }
}

struct PressableRowStyle: ButtonStyle {
    var radius: CGFloat = 16
    var selected = false

    func makeBody(configuration: Configuration) -> some View {
        PressableRowBody(configuration: configuration, radius: radius, selected: selected)
    }
}

private struct PressableRowBody: View {
    @Environment(\.appTheme) private var theme
    let configuration: ButtonStyleConfiguration
    let radius: CGFloat
    let selected: Bool

    var body: some View {
        configuration.label
            .background(
                selected ? theme.selection : configuration.isPressed ? theme.control : .clear,
                in: RoundedRectangle(cornerRadius: radius, style: .continuous)
            )
            .contentShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
            .opacity(configuration.isPressed && selected ? 0.8 : 1)
            .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
    }
}

struct ButtonRow<Content: View>: View {
    @Environment(\.layout) private var layout
    @ViewBuilder let content: Content

    var body: some View {
        if layout.stacked {
            VStack(spacing: 10) { content }
        } else {
            HStack(spacing: 12) {
                Spacer(minLength: 0)
                content
            }
        }
    }
}

struct AdaptiveButtonStyle: PrimitiveButtonStyle {
    let iconOnly: Bool

    func makeBody(configuration: Configuration) -> some View {
        if iconOnly {
            Button(role: configuration.role, action: configuration.trigger) { configuration.label }.buttonStyle(.icon)
        } else {
            Button(role: configuration.role, action: configuration.trigger) { configuration.label }.buttonStyle(.themed(.secondary))
        }
    }
}

extension PrimitiveButtonStyle where Self == AdaptiveButtonStyle {
    static func adaptive(iconOnly: Bool) -> AdaptiveButtonStyle { AdaptiveButtonStyle(iconOnly: iconOnly) }
}
