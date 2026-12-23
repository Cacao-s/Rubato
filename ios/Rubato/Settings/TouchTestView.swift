import RubatoCore
import RubatoKit
import RubatoRender
import SwiftUI

struct TouchTestView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var session = TouchTestSession()
    @State private var fingers: [FingerTouch] = []
    @State private var most = 0
    @State private var finished = false
    let previous: Int?
    let onSave: (Int) -> Void
    let onBack: () -> Void

    var body: some View {
        ZStack {
            MultiTouchSurface(onChange: track)
                .ignoresSafeArea()
                .accessibilityElement()
                .accessibilityLabel(tr(.touch_instruction))
                .accessibilityAddTraits(.allowsDirectInteraction)
                .accessibilityIdentifier("s11.surface")
            circles.ignoresSafeArea().allowsHitTesting(false)
            VStack(alignment: .leading, spacing: 4) {
                PageHeader(tr(.touch_title), id: "s11", onBack: onBack, swipesBack: false) {
                    Text(tr(.touch_this_max, most))
                        .type(.heading)
                        .monospacedDigit()
                        .foregroundStyle(theme.tint)
                        .allowsHitTesting(false)
                        .accessibilityIdentifier("s11.max")
                }
                VStack(alignment: .leading, spacing: 4) {
                    Text(tr(.touch_instruction)).type(.body).foregroundStyle(theme.text)
                    Text(tr(.touch_no_swipe)).type(.secondary).foregroundStyle(theme.secondaryText)
                }
                .allowsHitTesting(false)
                Spacer(minLength: 12).allowsHitTesting(false)
                footer
            }
            .pagePadding()
        }
        .defersEdgeGestures(true)
        .onChange(of: most) { if $0 > 0 { Haptics.impact(.light) } }
    }

    private var circles: some View {
        ZStack(alignment: .topLeading) {
            Color.clear
            ForEach(fingers) { finger in
                Circle()
                    .fill(theme.accent.color(alpha: 0.22))
                    .overlay(Circle().strokeBorder(theme.tint, lineWidth: 3))
                    .overlay(Text(String(finger.id)).themeType(.large).foregroundStyle(theme.text).offset(y: 26 * theme.fontCenterShift))
                    .frame(width: 92, height: 92)
                    .transition(reduceMotion ? .opacity : .scale(scale: 0.8).combined(with: .opacity))
                    .position(finger.location)
            }
        }
        .animation(.easeOut(duration: 0.14), value: fingers.map(\.id))
        .accessibilityHidden(true)
    }

    private var footer: some View {
        VStack(alignment: .leading, spacing: 8) {
            if finished {
                Text(most >= maxTouchPoints ? tr(.touch_result_all) : tr(.touch_result_some, most))
                    .type(.body, weight: .medium)
                    .foregroundStyle(theme.text)
                    .accessibilityIdentifier("s11.result")
            }
            Fitting {
                HStack(spacing: 12) {
                    facts
                    Spacer(minLength: 12)
                    actions
                }
            } narrow: {
                VStack(alignment: .leading, spacing: 8) {
                    facts
                    HStack(spacing: 12) { actions }
                }
            }
            .frame(minHeight: 44)
        }
        .animation(.easeOut(duration: 0.18), value: finished)
    }

    private var facts: some View {
        Fitting {
            HStack(spacing: 18) { factItems }
        } narrow: {
            VStack(alignment: .leading, spacing: 2) { factItems }
        }
        .type(.secondary)
        .monospacedDigit()
        .foregroundStyle(theme.secondaryText)
        .allowsHitTesting(false)
    }

    @ViewBuilder
    private var factItems: some View {
        Text(tr(.touch_status, fingers.count))
        Text(previous.map { tr(.touch_previous, $0) } ?? tr(.touch_none))
        Text(tr(.touch_rubato_max, maxTouchPoints))
    }

    @ViewBuilder
    private var actions: some View {
        if finished {
            Button(tr(.touch_retry)) {
                session.reset()
                sync()
            }
            .buttonStyle(.themed(.secondary))
            .accessibilityIdentifier("s11.retry")
            Button(tr(.touch_done)) { onSave(session.max) }
                .buttonStyle(.themed(.primary))
                .accessibilityIdentifier("s11.done")
        }
    }

    private func track(_ touches: [FingerTouch]) {
        guard !session.finished else { return }
        fingers = touches
        session.onPointerCount(touches.count)
        sync()
    }

    private func sync() {
        most = session.max
        finished = session.finished
        if finished { fingers = [] }
    }
}
