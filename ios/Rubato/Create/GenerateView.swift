import RubatoKit
import RubatoRender
import SwiftUI

struct GenerateRunningView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var confirming = false
    let title: String
    let range: String
    let stage: GenerationStage
    let progress: Float
    let onCancel: () -> Void

    private var overall: Double { Double(stage.overall(progress)) }

    var body: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 28 : 14) {
            if layout.roomy { Spacer(minLength: 0) }
            Text(tr(.s4_title, title, range))
                .type(.title)
                .foregroundStyle(theme.text)
                .lineLimit(layout.roomy ? 4 : 2)
                .accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 10) {
                ForEach(GenerationStage.allCases, id: \.self, content: row)
            }
            .padding(.top, 4)
            if !layout.roomy { Spacer(minLength: 0) }
            VStack(alignment: .trailing, spacing: 6) {
                DigitText("\(Int(overall * 100))%", style: .display).foregroundStyle(theme.text)
                ProgressTrack(value: overall)
            }
            .padding(.top, layout.roomy ? 0 : -64)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(tr(stage.label))
            .accessibilityValue("\(Int(overall * 100))%")
            .accessibilityAddTraits(.updatesFrequently)
            .accessibilityIdentifier("s4.progress")
            if layout.roomy { Spacer(minLength: 0) }
            HStack(spacing: 16) {
                Text(tr(.s4_stay)).type(.secondary).foregroundStyle(theme.secondaryText)
                Spacer(minLength: 12)
                Button(tr(.common_cancel)) { confirming = true }
                    .buttonStyle(.themed(.secondary))
                    .accessibilityIdentifier("s4.cancel")
            }
        }
        .pagePadding()
        .padding(.top, layout.roomy ? 0 : 6)
        .edgeSwipeBack { confirming = true }
        .alert(tr(.s4_cancel_title), isPresented: $confirming) {
            Button(tr(.s4_cancel_keep), role: .cancel) {}
            Button(tr(.s4_cancel_confirm), role: .destructive, action: onCancel)
        } message: {
            Text(tr(.s4_cancel_body))
        }
        .onChange(of: stage) { announce(tr($0.label)) }
    }

    private func row(_ item: GenerationStage) -> some View {
        let done = item.rawValue < stage.rawValue
        let current = item == stage
        return HStack(spacing: 12) {
            SwapSymbol(name: done ? "checkmark.circle.fill" : current ? "circle.inset.filled" : "circle")
                .foregroundStyle(done || current ? theme.tint : theme.secondaryText.opacity(0.7))
                .frame(width: 22)
            Text(tr(item.label)).foregroundStyle(done || current ? theme.text : theme.secondaryText)
        }
        .type(.body, weight: current ? .semibold : .regular)
        .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: stage)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(current ? .isSelected : [])
    }
}

struct ProgressTrack: View {
    @Environment(\.appTheme) private var theme
    let value: Double
    var height: CGFloat = 8

    var body: some View {
        GeometryReader { proxy in
            ZStack(alignment: .leading) {
                Capsule().fill(theme.control)
                Capsule()
                    .fill(theme.tint)
                    .frame(width: max(height, proxy.size.width * min(max(value, 0), 1)))
            }
        }
        .frame(height: height)
        .animation(.linear(duration: 0.2), value: value)
    }
}

struct GenerateDoneView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let songUri: String?
    let title: String
    let difficulty: Int
    let tap: Int
    let hold: Int
    let line: Int
    let startMs: Int64
    let endMs: Int64
    let modelProblems: [String]
    let onGames: () -> Void
    let onEdit: (() -> Void)?
    let onPlay: (() -> Void)?

    var body: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 28 : 12) {
            if layout.roomy { Spacer(minLength: 0).layoutPriority(-1) }
            FadingScroll(hugs: layout.roomy) {
                HStack(alignment: .top, spacing: layout.columnGap) {
                    if !layout.stacked { CoverImage(songUri, size: layout.roomy ? 200 : 132) }
                    VStack(alignment: .leading, spacing: 10) {
                        Text(tr(.s4_done_title, title))
                            .type(.large)
                            .foregroundStyle(theme.text)
                            .lineLimit(3)
                            .accessibilityAddTraits(.isHeader)
                            .accessibilityIdentifier("s4.done")
                        Text(tr(.common_difficulty, difficulty)).themeType(.title).foregroundStyle(theme.tint)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(tr(.s4_done_counts, tap + hold + line, tap, hold, line))
                            Text(tr(.s4_done_range, clockRange(startMs, endMs), clock(endMs - startMs)))
                        }
                        .type(.body)
                        .monospacedDigit()
                        .foregroundStyle(theme.secondaryText)
                        .fixedSize(horizontal: false, vertical: true)
                        if !modelProblems.isEmpty {
                            WarningLine(tr(.s4_model_problems, modelProblems.joined(separator: "; ")))
                        }
                    }
                }
                .padding(.top, layout.roomy ? 0 : 8)
            }
            if layout.roomy { Spacer(minLength: 0).layoutPriority(-1) }
            ButtonRow {
                Button(tr(.common_back_to_games), action: onGames)
                    .buttonStyle(.themed(.secondary, expands: layout.stacked))
                    .accessibilityIdentifier("s4.games")
                if let onEdit {
                    Button(tr(.s4_edit_first), action: onEdit)
                        .buttonStyle(.themed(.secondary, expands: layout.stacked))
                        .accessibilityIdentifier("s4.edit")
                }
                if let onPlay {
                    Button(tr(.s4_play), action: onPlay)
                        .buttonStyle(.themed(.primary, expands: layout.stacked))
                        .accessibilityIdentifier("s4.play")
                }
            }
        }
        .pagePadding()
        .edgeSwipeBack(onGames)
        .onAppear { Haptics.notify(.success) }
    }
}

struct GenerateFailedView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let message: String
    let canRetryRange: Bool
    let onOtherSong: () -> Void
    let onOtherRange: () -> Void
    let onRetry: () -> Void
    let onBack: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 28 : 20) {
            Spacer(minLength: 0)
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(theme.warning).accessibilityHidden(true)
                Text(tr(.s4_failed, message))
                    .foregroundStyle(theme.text)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("s4.failed")
            }
            .type(.title)
            Spacer(minLength: 0)
            ButtonRow {
                Button(tr(.common_other_song), action: onOtherSong)
                    .buttonStyle(.themed(.secondary, expands: layout.stacked))
                    .accessibilityIdentifier("s4.otherSong")
                if canRetryRange {
                    Button(tr(.s4_other_range), action: onOtherRange)
                        .buttonStyle(.themed(.secondary, expands: layout.stacked))
                        .accessibilityIdentifier("s4.otherRange")
                }
                Button(tr(.common_try_again), action: onRetry)
                    .buttonStyle(.themed(.primary, expands: layout.stacked))
                    .accessibilityIdentifier("s4.retry")
            }
        }
        .pagePadding()
        .edgeSwipeBack(onBack)
    }
}
