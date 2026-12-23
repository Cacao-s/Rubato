import RubatoKit
import RubatoRender
import SwiftUI

struct EditorTransport: View {
    @Environment(\.appTheme) private var theme
    @ObservedObject var controller: EditorController
    let frames: EditorFrames
    let labelled: Bool
    let timeOnTop: Bool
    let spacing: CGFloat
    let keys: Bool

    var body: some View {
        if timeOnTop {
            VStack(spacing: spacing) {
                HStack(spacing: 12) {
                    EditorClock(controller: controller, frames: frames)
                    Spacer(minLength: 0)
                    loading
                }
                .frame(minHeight: 28)
                HStack(spacing: 8) {
                    passes
                    Spacer(minLength: 0)
                    steps
                }
            }
        } else {
            HStack(spacing: 8) {
                passes
                Spacer().frame(width: 8)
                steps
                Spacer(minLength: 8)
                VStack(alignment: .trailing, spacing: 0) {
                    EditorClock(controller: controller, frames: frames)
                    loading
                }
            }
        }
    }

    @ViewBuilder
    private var passes: some View {
        TransportButton(label: .s8_prev_pass_label, short: .s8_prev_pass, symbol: "backward.end.fill", labelled: labelled, action: controller.previousPass)
            .shortcut(.leftArrow, when: keys)
            .accessibilityIdentifier("s8.prevPass")
        Button(action: controller.togglePlay) {
            Label {
                Text(tr(controller.playing ? .s8_pause : .s8_play))
            } icon: {
                SwapSymbol(name: controller.playing ? "pause.fill" : "play.fill").offset(x: controller.playing ? 0 : 1)
            }
        }
        .buttonStyle(PlayButtonStyle())
        .shortcut(.space, [], when: keys)
        .opacity(controller.songState.isLoading ? 0.5 : 1)
        .accessibilityIdentifier("s8.play")
        TransportButton(label: .s8_next_pass_label, short: .s8_next_pass, symbol: "forward.end.fill", labelled: labelled, trailing: true, action: controller.nextPass)
            .shortcut(.rightArrow, when: keys)
            .accessibilityIdentifier("s8.nextPass")
    }

    @ViewBuilder
    private var steps: some View {
        TransportButton(label: .s8_step_back_label, short: .s8_step_back, symbol: "chevron.backward", labelled: labelled, action: controller.stepBack)
            .shortcut(.leftArrow, [], when: keys)
            .accessibilityIdentifier("s8.stepBack")
        TransportButton(label: .s8_step_forward_label, short: .s8_step_forward, symbol: "chevron.forward", labelled: labelled, trailing: true, action: controller.stepForward)
            .shortcut(.rightArrow, [], when: keys)
            .accessibilityIdentifier("s8.stepForward")
    }

    @ViewBuilder
    private var loading: some View {
        if case .loading(let progress) = controller.songState {
            Text(tr(.s8_loading_song, Int(progress * 100)))
                .type(.caption)
                .monospacedDigit()
                .foregroundStyle(theme.secondaryText)
                .fixedSize()
                .accessibilityIdentifier("s8.loading")
        }
    }
}

private struct EditorClock: View {
    @Environment(\.appTheme) private var theme
    @ObservedObject var controller: EditorController
    @ObservedObject var frames: EditorFrames

    var body: some View {
        Text(EditorRenderer.position(controller.timeMs, controller.state.rangeEndMs))
            .type(.secondary, weight: .medium)
            .monospacedDigit()
            .foregroundStyle(theme.text)
            .lineLimit(1)
            .fixedSize()
            .accessibilityAddTraits(.updatesFrequently)
            .accessibilityIdentifier("s8.time")
    }
}

private struct TransportButton: View {
    let label: StringKey
    let short: StringKey
    let symbol: String
    let labelled: Bool
    var trailing = false
    let action: () -> Void

    var body: some View {
        if labelled {
            Button(action: action) {
                HStack(spacing: 6) {
                    if !trailing { icon }
                    Text(tr(short))
                    if trailing { icon }
                }
            }
            .buttonStyle(.themed(.secondary))
            .accessibilityLabel(tr(label))
        } else {
            Button(action: action) { Label(tr(label), systemImage: symbol) }.buttonStyle(.icon)
        }
    }

    private var icon: some View { Image(systemName: symbol).imageScale(.small).accessibilityHidden(true) }
}

private struct PlayButtonStyle: ButtonStyle {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .labelStyle(.iconOnly)
            .type(.heading)
            .frame(width: layout.scaled(56), height: layout.scaled(44))
            .foregroundStyle(theme.onTint)
            .background(theme.tint, in: Capsule())
            .contentShape(Capsule())
            .hoverEffect(.highlight)
            .scaleEffect(configuration.isPressed ? 0.96 : 1)
            .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
    }
}

struct EditorTrack: View {
    @Environment(\.appTheme) private var theme
    @ObservedObject var controller: EditorController
    let frames: EditorFrames
    let crowded: [Int64]

    var body: some View {
        let state = controller.state
        Playhead(
            controller: controller, frames: frames, startMs: state.rangeStartMs, endMs: state.rangeEndMs, noteTimes: state.playable.map(\.t),
            waveform: controller.waveform, marks: CrowdedMarks(spots: crowded, startMs: state.rangeStartMs, endMs: state.rangeEndMs)
        )
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(theme.imageOutline, lineWidth: 1).allowsHitTesting(false))
    }

    private struct Playhead: View {
        @ObservedObject var controller: EditorController
        @ObservedObject var frames: EditorFrames
        let startMs: Int64
        let endMs: Int64
        let noteTimes: [Int64]
        let waveform: [Float]?
        let marks: CrowdedMarks

        var body: some View {
            EditorTimeline(
                rangeStartMs: startMs, rangeEndMs: endMs, noteTimes: noteTimes, waveform: waveform, timeMs: controller.timeMs, onSeek: controller.seekTo
            )
            .overlay { marks }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(tr(.s8_timeline))
            .accessibilityValue(EditorRenderer.position(controller.timeMs, endMs))
            .accessibilityAdjustableAction { direction in
                switch direction {
                case .increment: controller.nextPass()
                case .decrement: controller.previousPass()
                @unknown default: break
                }
            }
            .accessibilityIdentifier("s8.timeline")
        }
    }
}

private struct CrowdedMarks: View {
    @Environment(\.appTheme) private var theme
    let spots: [Int64]
    let startMs: Int64
    let endMs: Int64

    var body: some View {
        GeometryReader { proxy in
            ForEach(spots, id: \.self) { time in
                Image(systemName: "exclamationmark.triangle.fill")
                    .type(.caption)
                    .foregroundStyle(theme.warning)
                    .position(x: CGFloat(time - startMs) / CGFloat(max(endMs - startMs, 1)) * proxy.size.width, y: 9)
            }
        }
        .allowsHitTesting(false)
    }
}
