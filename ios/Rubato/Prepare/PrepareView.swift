import RubatoCore
import RubatoKit
import RubatoRender
import SwiftUI

struct PrepareActions {
    var back: () -> Void = {}
    var retry: () -> Void = {}
    var reassign: () -> Void = {}
    var playWithoutMusic: () -> Void = {}
    var calibrate: () -> Void = {}
    var skipCalibration: () -> Void = {}
    var edit: () -> Void = {}
    var testTouch: () -> Void = {}
    var playAnyway: () -> Void = {}
}

struct PrepareView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let game: GameListItem
    let best: BestRecord?
    let chartChanged: Bool
    let progress: Float
    let loaded: Bool
    let hasMusic: Bool
    let output: OutputDevice?
    let offsetMs: Int
    let callNotice: Bool
    let alert: PrepareAlert?
    let actions: PrepareActions

    var body: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 28 : 12) {
            PageHeader(tr(.s14_title), id: "s14", onBack: actions.back)
            if layout.roomy { Spacer(minLength: 0).layoutPriority(-1) }
            FadingScroll(hugs: layout.roomy) { summary }
            if layout.roomy { Spacer(minLength: 0).layoutPriority(-1) }
            if loaded {
                state
            } else {
                loading
            }
        }
        .pagePadding()
        .background { PlayBackdrop() }
    }

    private var summary: some View {
        HStack(alignment: .top, spacing: 20) {
            CoverImage(game.song?.uri, size: layout.stacked ? 112 : layout.wide ? 220 : layout.roomy ? 168 : 96)
            VStack(alignment: .leading, spacing: 4) {
                Text(game.displayTitle())
                    .type(.large)
                    .foregroundStyle(theme.text)
                    .lineLimit(2)
                    .minimumScaleFactor(0.8)
                    .accessibilityAddTraits(.isHeader)
                Fitting {
                    HStack(spacing: 14) { credits }
                } narrow: {
                    VStack(alignment: .leading, spacing: 2) { credits }
                }
                .lineLimit(1)
                .type(.body)
                .foregroundStyle(theme.secondaryText)
                facts.padding(.top, 6)
            }
        }
    }

    @ViewBuilder
    private var credits: some View {
        if let artist = game.artist { Text(artist) }
        Text(clockRange(game.rangeStartMs, game.rangeEndMs)).monospacedDigit().layoutPriority(1)
    }

    private var facts: some View {
        Fitting {
            HStack(alignment: .firstTextBaseline, spacing: 20) { factItems }
        } narrow: {
            VStack(alignment: .leading, spacing: 4) { factItems }
        }
        .lineLimit(1)
        .minimumScaleFactor(0.7)
        .themeType(.heading)
    }

    @ViewBuilder
    private var factItems: some View {
        Text(tr(.common_difficulty, game.difficulty)).foregroundStyle(theme.tint)
        if game.speed != .normal { Text(tr(.common_speed, speedText(game.speed))).foregroundStyle(theme.text) }
        if let best {
            Text(tr(.s14_best, rankText(best.rank), scoreText(best.score))).foregroundStyle(theme.text)
            if chartChanged { Text(tr(.common_chart_changed)).type(.secondary, weight: .medium).foregroundStyle(theme.warning) }
        }
    }

    private var loading: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(tr(.s14_loading, Int(progress * 100))).type(.body).monospacedDigit().foregroundStyle(theme.text)
            ProgressTrack(value: Double(progress))
        }
        .padding(.bottom, 8)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.updatesFrequently)
        .accessibilityIdentifier("s14.loading")
    }

    @ViewBuilder
    private var state: some View {
        if callNotice {
            prompt(tr(.s14_call_notice)) {
                Button(tr(.common_retry), action: actions.retry)
                    .buttonStyle(.themed(.primary, expands: layout.stacked))
                    .accessibilityIdentifier("s14.retry")
            }
        } else if let alert {
            alertView(alert)
        } else {
            outputLine
        }
    }

    private var outputLine: some View {
        Text(hasMusic ? tr(.s14_output, output.map { outputLabel($0) } ?? "–", formatOffset(offsetMs)) : tr(.s14_no_sound, offsetMs))
            .type(.secondary)
            .monospacedDigit()
            .foregroundStyle(theme.secondaryText)
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityIdentifier("s14.output")
    }

    @ViewBuilder
    private func alertView(_ alert: PrepareAlert) -> some View {
        switch alert {
        case .missingMusic:
            prompt(tr(.s14_missing_music)) {
                secondary(.s14_reassign, id: "s14.reassign", action: actions.reassign)
                primary(.common_start, id: "s14.start", action: actions.playWithoutMusic)
            }
        case .uncalibrated(let device):
            prompt(tr(.s14_uncalibrated, outputLabel(device))) {
                secondary(.s14_skip, id: "s14.skip", action: actions.skipCalibration)
                primary(.s14_calibrate_first, id: "s14.calibrate", action: actions.calibrate)
            }
        case .touchLimit(let simultaneous, let fingers, let guaranteed):
            prompt(fingers.map { tr(.s14_touch_known, simultaneous, $0) } ?? tr(.s14_touch_unknown, simultaneous, guaranteed)) {
                if fingers != nil { secondary(.common_edit_level, id: "s14.edit", action: actions.edit) }
                secondary(fingers == nil ? .s14_touch_test : .s14_touch_retest, id: "s14.touchTest", action: actions.testTouch)
                primary(.s14_play_anyway, id: "s14.playAnyway", action: actions.playAnyway)
            }
        }
    }

    private func prompt(_ text: String, @ViewBuilder buttons: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 6) {
                outputLine
                WarningLine(text).accessibilityIdentifier("s14.alert")
            }
            ButtonRow { buttons() }
        }
        .padding(16)
        .background(theme.floating, in: RoundedRectangle(cornerRadius: 28, style: .continuous))
    }

    private func primary(_ title: StringKey, id: String, action: @escaping () -> Void) -> some View {
        Button(tr(title), action: action).buttonStyle(.themed(.primary, expands: layout.stacked)).accessibilityIdentifier(id)
    }

    private func secondary(_ title: StringKey, id: String, action: @escaping () -> Void) -> some View {
        Button(tr(title), action: action).buttonStyle(.themed(.secondary, expands: layout.stacked)).accessibilityIdentifier(id)
    }
}
