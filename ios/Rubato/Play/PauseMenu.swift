import RubatoCore
import RubatoKit
import RubatoRender
import SwiftUI
import UIKit

struct PauseMenu: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var confirmingEnd = false
    let controller: PlayController
    let reason: UiText?
    let notice: UiText?
    let uncalibrated: OutputDevice?
    let onCalibrate: () -> Void
    let onEnd: () -> Void

    var body: some View {
        PlayPanel(id: "s6", onEscape: controller.resume) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .firstTextBaseline) {
                    Text(tr(.s6_paused)).type(.title).accessibilityAddTraits(.isHeader)
                    Spacer(minLength: 12)
                    Text(progress).monospacedDigit().type(.body).fixedSize().accessibilityIdentifier("s6.time")
                }
                HStack(alignment: .firstTextBaseline) {
                    Text(controller.song.displayTitle()).type(.body).lineLimit(1)
                    Spacer(minLength: 12)
                    Text(tr(.common_difficulty, controller.song.difficulty)).type(.body).fixedSize()
                }
                .foregroundStyle(theme.secondaryText)
                Text(tr(.s6_score_combo, scoreText(controller.game.summary().score), controller.game.combo()))
                    .themeType(.heading)
                    .accessibilityIdentifier("s6.score")
                if let reason { WarningLine(reason.text()).accessibilityIdentifier("s6.reason") }
                if let uncalibrated { calibrationLine(uncalibrated) }
                if let notice { WarningLine(notice.text()).accessibilityIdentifier("s6.notice") }
            }
            .foregroundStyle(theme.text)
        } actions: {
            VStack(spacing: 10) {
                HStack(spacing: 10) {
                    if uncalibrated != nil, largeType { calibrate(expands: true) }
                    Button(tr(.s6_resume), action: controller.resume)
                        .buttonStyle(.themed(.primary, expands: true))
                        .keyboardShortcut(.cancelAction)
                        .accessibilityIdentifier("s6.resume")
                }
                HStack(alignment: .top, spacing: 10) {
                    Button(tr(.s6_restart), action: controller.restart)
                        .buttonStyle(.themed(.secondary, expands: true))
                        .accessibilityIdentifier("s6.restart")
                    VStack(spacing: 4) {
                        Button(action: end) { Text(tr(confirmingEnd ? .s6_end_confirm : .s5_end)).transaction { $0.animation = nil } }
                            .buttonStyle(.themed(confirmingEnd ? .destructive : .secondary, expands: true))
                            .accessibilityIdentifier("s6.end")
                        Text(tr(.s6_end_note))
                            .type(.caption)
                            .foregroundStyle(theme.secondaryText)
                            .opacity(confirmingEnd ? 1 : 0)
                            .accessibilityHidden(!confirmingEnd)
                    }
                }
            }
            .padding(.bottom, -10)
        }
        .task(id: confirmingEnd) {
            guard confirmingEnd, !voiceOver else { return }
            await pause(ms: 3_000)
            if !Task.isCancelled { confirmingEnd = false }
        }
    }

    private var largeType: Bool { dynamicTypeSize > .xLarge }

    private func calibrationLine(_ output: OutputDevice) -> some View {
        HStack(spacing: 12) {
            WarningLine(tr(.s6_uncalibrated, outputLabel(output)))
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityIdentifier("s6.uncalibrated")
            if !largeType { calibrate(expands: false).fixedSize() }
        }
    }

    private func calibrate(expands: Bool) -> some View {
        Button(tr(.s6_calibrate), action: onCalibrate)
            .buttonStyle(.themed(.secondary, expands: expands))
            .accessibilityIdentifier("s6.calibrate")
    }

    private var progress: String {
        let song = controller.song
        let length = song.rangeEndMs - song.rangeStartMs
        let elapsed = min(max(controller.pausedAtMs - Double(song.rangeStartMs), 0), Double(length))
        return "\(clock(Int64(elapsed))) / \(clock(length))"
    }

    private func end() {
        if confirmingEnd { return onEnd() }
        confirmingEnd = true
        announce("\(tr(.s6_end_confirm)), \(tr(.s6_end_note))")
    }
}

struct BlockedPanel: View {
    @Environment(\.appTheme) private var theme
    let text: String
    let endLabel: String
    let onRetry: () -> Void
    let onEnd: () -> Void

    var body: some View {
        PlayPanel(id: "s5.blocked", onEscape: onEnd) {
            Text(text)
                .type(.heading)
                .foregroundStyle(theme.text)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        } actions: {
            HStack(spacing: 10) {
                Button(endLabel, action: onEnd).buttonStyle(.themed(.secondary, expands: true)).accessibilityIdentifier("s5.end")
                Button(tr(.common_try_again), action: onRetry).buttonStyle(.themed(.primary, expands: true)).accessibilityIdentifier("s5.retry")
            }
        }
    }
}

/// Unlike `ThemedDialog`, a tap outside does nothing: when play stops by itself, fingers are still tapping.
private struct PlayPanel<Content: View, Actions: View>: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @State private var settled = false
    let id: String
    let onEscape: () -> Void
    @ViewBuilder let content: Content
    @ViewBuilder let actions: Actions

    var body: some View {
        ZStack {
            Color.black.opacity(theme.bright ? 0.35 : 0.55).padding(-40).ignoresSafeArea().accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 16) {
                FadingScroll(hugs: true) { content }
                actions
            }
            .padding(20)
            .frame(maxWidth: 440 * layout.scale)
            .background {
                RoundedRectangle(cornerRadius: 28, style: .continuous)
                    .fill(theme.floating)
                    .shadow(color: .black.opacity(0.28), radius: 28, y: 12)
            }
            .padding(16)
            .allowsHitTesting(settled)
            .accessibilityElement(children: .contain)
            .accessibilityAddTraits(.isModal)
            .accessibilityAction(.escape, onEscape)
            .accessibilityIdentifier(id)
        }
        .task {
            UIAccessibility.post(notification: .screenChanged, argument: nil)
            await pause(ms: 350)
            settled = true
        }
    }
}
