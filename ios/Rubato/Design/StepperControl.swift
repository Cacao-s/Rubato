import RubatoRender
import SwiftUI

struct StepperControl: View {
    @Environment(\.appTheme) private var theme
    let label: String
    let value: String
    let id: String
    var enabled = true
    var minWidth: CGFloat = 52
    let onStep: (Int) -> Void

    var body: some View {
        HStack(spacing: 4) {
            Text(label)
                .type(.body)
                .foregroundStyle(theme.secondaryText)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .padding(.trailing, 6)
            step("minus", by: -1).accessibilityIdentifier("\(id).minus")
            ZStack {
                Text(widest).hidden().accessibilityHidden(true)
                Text(value)
            }
            .themeType(.heading)
            .foregroundStyle(theme.text)
            .lineLimit(1)
            .fixedSize()
            .frame(minWidth: minWidth)
            step("plus", by: 1).accessibilityIdentifier("\(id).plus")
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(label)
        .accessibilityValue(value)
    }

    private var widest: String { String(value.map { $0.isNumber ? "0" : $0 }) }

    private func step(_ symbol: String, by steps: Int) -> some View {
        RepeatButton { onStep(steps) } label: {
            Label("\(label) \(steps > 0 ? "+" : "−")", systemImage: symbol)
        }
        .disabled(!enabled)
        .accessibilityValue(value)
    }
}

private struct RepeatButton<Content: View>: View {
    @State private var hold = StepHold()
    let action: () -> Void
    @ViewBuilder let label: Content

    var body: some View {
        let _ = hold.action = action
        Button(action: hold.tap) { label }
            .buttonStyle(IconButtonStyle(onPress: hold.press))
            .onDisappear { hold.press(false) }
    }
}

@MainActor
private final class StepHold {
    var action: () -> Void = {}
    private var repeated = false
    private var job: Task<Void, Never>?

    func tap() {
        if !repeated { action() }
        repeated = false
    }

    func press(_ down: Bool) {
        job?.cancel()
        job = nil
        guard down else { return }
        repeated = false
        job = Task { [weak self] in
            await pause(ms: 400)
            while !Task.isCancelled {
                self?.fire()
                await pause(ms: 90)
            }
        }
    }

    private func fire() {
        repeated = true
        action()
    }
}
