import RubatoCore
import RubatoKit
import RubatoRender
import SwiftUI

struct ResultView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var hit = false
    @State private var counted = false
    let songUri: String?
    let title: String
    let artist: String?
    let difficulty: Int
    let speed: PlaySpeed
    let summary: ScoreSummary
    let best: BestUpdate?
    let onGames: () -> Void
    let onEdit: (() -> Void)?
    let onReplay: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: layout.stacked ? 14 : layout.roomy ? 32 : 10) {
            header
            Spacer(minLength: 0).layoutPriority(-1)
            outcome
            Spacer(minLength: 0).layoutPriority(-1)
            footer
        }
        .pagePadding()
        .background { PlayBackdrop().opacity(layout.stacked ? 0.3 : 1) }
        .edgeSwipeBack(onGames)
        .task { await reveal() }
    }

    private func reveal() async {
        guard !hit else { return }
        if reduceMotion {
            hit = true
            counted = true
            UiSound.result.play()
            return
        }
        await pause(ms: RankStage.sweepMs)
        if Task.isCancelled { return }
        hit = true
        Haptics.impact(.medium)
        UiSound.result.play()
        withAnimation(.easeOut(duration: 0.9)) { counted = true }
    }

    private var header: some View {
        HStack(spacing: 12) {
            CoverImage(songUri, size: 44)
            VStack(alignment: .leading, spacing: 1) {
                Text(title).type(.heading).foregroundStyle(theme.text)
                if let artist { Text(artist).type(.secondary).foregroundStyle(theme.secondaryText) }
                if layout.stacked { level }
            }
            .lineLimit(1)
            Spacer(minLength: 12)
            if !layout.stacked { level.fixedSize() }
        }
        .accessibilityElement(children: .combine)
    }

    private var level: some View {
        HStack(spacing: 14) {
            Text(tr(.common_difficulty, difficulty))
            if speed != .normal { Text(tr(.common_speed, speedText(speed))) }
        }
        .themeType(.heading)
        .foregroundStyle(theme.secondaryText)
    }

    @ViewBuilder
    private var outcome: some View {
        if layout.stacked {
            FadingScroll(hugs: true) {
                VStack(alignment: .leading, spacing: 24) {
                    RankStage(rank: summary.rank, hit: hit).frame(height: 180)
                    numbers
                }
            }
        } else {
            HStack(alignment: .center, spacing: layout.columnGap) {
                RankStage(rank: summary.rank, hit: hit)
                    .frame(width: stage)
                    .frame(maxHeight: layout.roomy ? stage : 190)
                numbers.environment(\.layout, layout.zoomed(layout.wide ? min(max(layout.width / 1024, 1), 1.35) : 1))
            }
        }
    }

    private var stage: CGFloat {
        guard layout.roomy else { return 210 }
        return layout.wide ? min(layout.width * 0.3, 420) : 240
    }

    private var numbers: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 22 : 12) {
            Fitting {
                HStack(alignment: .firstTextBaseline, spacing: 18) { score }
            } narrow: {
                VStack(alignment: .leading, spacing: 4) { score }
            }
            Fitting {
                HStack(alignment: .top, spacing: layout.roomy ? 32 : 22) {
                    ForEach(counts, id: \.label) { count($0) }
                }
            } narrow: {
                VStack(alignment: .leading, spacing: 12) {
                    ForEach(rows, id: \.first?.label) { row in
                        HStack(alignment: .top, spacing: 12) {
                            ForEach(row, id: \.label) { count($0).frame(maxWidth: .infinity, alignment: .leading) }
                            ForEach(row.count..<columns, id: \.self) { _ in Color.clear.frame(maxWidth: .infinity, maxHeight: 0) }
                        }
                    }
                }
            }
            if let bestLine {
                Fitting {
                    HStack(alignment: .firstTextBaseline, spacing: 14) { record(bestLine) }
                } narrow: {
                    VStack(alignment: .leading, spacing: 4) { record(bestLine) }
                }
                .accessibilityIdentifier("s7.best")
            }
        }
    }

    @ViewBuilder
    private var score: some View {
        CountingScore(value: counted ? Double(summary.score) : 0)
            .foregroundStyle(theme.text)
            .accessibilityElement()
            .accessibilityLabel(tr(.s7_score, scoreText(summary.score)))
            .accessibilityIdentifier("s7.score")
        if let newLabel {
            Text(newLabel)
                .themeType(.title)
                .foregroundStyle(theme.tint)
                .fixedSize()
                .opacity(counted ? 1 : 0)
                .scaleEffect(counted || reduceMotion ? 1 : 0.9, anchor: .leading)
                .accessibilityIdentifier("s7.new")
        }
    }

    @ViewBuilder
    private func record(_ line: String) -> some View {
        Text(line).themeType(.body).foregroundStyle(theme.secondaryText)
        if best?.chartChanged == true {
            Text(tr(.common_chart_changed)).type(.secondary, weight: .medium).foregroundStyle(theme.warning)
        }
    }

    private struct Count {
        let label: String
        let value: Int
        let color: Color
    }

    private var counts: [Count] {
        [
            Count(label: tr(.s7_perfect), value: summary.perfect, color: theme.perfect.color),
            Count(label: tr(.s7_great), value: summary.great, color: theme.great.color),
            Count(label: tr(.s7_good), value: summary.good, color: theme.good.color),
            Count(label: tr(.s7_miss), value: summary.miss, color: theme.miss.color),
            Count(label: tr(.stat_max_combo), value: summary.maxCombo, color: theme.secondaryText),
        ]
    }

    private var columns: Int { layout.roomy && !layout.wide ? 2 : 3 }

    private var rows: [[Count]] {
        let counts = counts
        return stride(from: 0, to: counts.count, by: columns).map { Array(counts[$0..<min($0 + columns, counts.count)]) }
    }

    private func count(_ count: Count) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(count.label).themeType(.secondary).foregroundStyle(count.color)
            Text(String(count.value)).themeType(.title).foregroundStyle(theme.text)
        }
        .fixedSize()
        .accessibilityElement(children: .combine)
    }

    private var newLabel: String? {
        switch best?.outcome {
        case .first: tr(.s7_new)
        case .newRecord: tr(.s7_new_record)
        default: nil
        }
    }

    private var bestLine: String? {
        guard let best else { return nil }
        switch best.outcome {
        case .first: return nil
        case .newRecord: return best.previous.map { tr(.s7_previous_best, rankText($0.rank), scoreText($0.score)) }
        case .refreshed, .unchanged: return tr(.s7_best, rankText(best.current.rank), scoreText(best.current.score))
        }
    }

    private var footer: some View {
        ButtonRow {
            Button(tr(.common_back_to_games), action: onGames)
                .buttonStyle(.themed(.secondary, expands: layout.stacked))
                .accessibilityIdentifier("s7.games")
            if let onEdit {
                Button(tr(.common_edit_level), action: onEdit)
                    .buttonStyle(.themed(.secondary, expands: layout.stacked))
                    .accessibilityIdentifier("s7.edit")
            }
            Button(tr(.s7_replay), action: onReplay)
                .buttonStyle(.themed(.primary, expands: layout.stacked))
                .accessibilityIdentifier("s7.replay")
        }
    }
}

private struct CountingScore: View, Animatable {
    var value: Double

    nonisolated var animatableData: Double {
        get { value }
        set { value = newValue }
    }

    var body: some View {
        DigitText(scoreText(Int64(value.rounded())), style: .display)
    }
}

struct RankStage: View {
    static let sweepMs = 420

    @Environment(\.appTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var swept = false
    let rank: Rank
    let hit: Bool

    var body: some View {
        GeometryReader { proxy in
            let size = proxy.size
            let line = size.height * 0.84
            let glyph = min(size.height * 0.82, size.width * 0.62)
            ZStack(alignment: .topLeading) {
                Circle()
                    .strokeBorder(theme.tint, lineWidth: 3)
                    .frame(width: size.height, height: size.height)
                    .scaleEffect(hit ? 1.25 : 0.4)
                    .opacity(hit || reduceMotion ? 0 : 0.7)
                    .position(x: size.width / 2, y: line - glyph * 0.36)
                    .animation(.easeOut(duration: 0.5), value: hit)
                    .opacity(swept ? 1 : 0)
                judgeLine(width: size.width)
                    .position(x: size.width / 2, y: swept || reduceMotion ? line : size.height * 0.04)
                    .animation(.easeIn(duration: Double(Self.sweepMs) / 1000), value: swept)
                Text(rankLabel(rank))
                    .font(ThemeFonts.font(theme, size: glyph))
                    .foregroundStyle(theme.tint)
                    .shadow(color: theme.accent.color(alpha: theme.bright ? 0.25 : 0.5), radius: 18)
                    .fixedSize()
                    .scaleEffect(hit || reduceMotion ? 1 : 1.18, anchor: .bottom)
                    .opacity(hit ? 1 : 0)
                    .animation(.spring(response: 0.38, dampingFraction: 0.7), value: hit)
                    .position(x: size.width / 2, y: line - glyph * (0.42 - theme.fontCenterShift * 0.6))
            }
        }
        .onAppear { swept = true }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(tr(.stat_rank))
        .accessibilityValue(rankLabel(rank))
        .accessibilityIdentifier("s7.rank")
    }

    private func judgeLine(width: CGFloat) -> some View {
        ZStack {
            LinearGradient(
                colors: [theme.judgeLine.color(alpha: 0), theme.judgeLine.color(alpha: 0.3), theme.judgeLine.color(alpha: 0)], startPoint: .top, endPoint: .bottom
            )
            .frame(height: 26)
            theme.judgeLine.color.frame(height: 3)
        }
        .frame(width: width)
        .mask(LinearGradient(colors: [.clear, .black, .black, .clear], startPoint: .leading, endPoint: .trailing))
    }
}
