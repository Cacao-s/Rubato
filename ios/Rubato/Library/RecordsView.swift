import RubatoCore
import RubatoKit
import RubatoRender
import SwiftUI

struct RecordsView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @ObservedObject private var localizer = Localizer.shared
    let title: String
    let records: [PlayRecord]?
    let failed: Bool
    @Binding var scope: RecordsModel.Scope
    let onStart: () -> Void
    let onRetry: () -> Void
    let onBack: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 20 : 8) {
            PageHeader(tr(.s18_title), id: "s18", onBack: onBack) {
                if !layout.stacked { scopes.frame(width: layout.scaled(260)) }
            }
            if layout.stacked { scopes }
            if failed {
                message(tr(.s18_load_failed), button: tr(.common_retry), id: "s18.retry", action: onRetry)
            } else if let records {
                if records.isEmpty {
                    message(tr(.s18_empty_title), hint: tr(.s18_empty_hint), button: tr(.common_start), id: "s18.start", action: onStart)
                } else {
                    summary(records.count)
                    list(records)
                }
            } else {
                ProgressView().tint(theme.tint).frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .pagePadding()
        .padding(.bottom, -layout.pageBottom)
    }

    private var scopes: some View {
        ChoiceStrip(
            options: [
                .init(value: .game, title: tr(.s18_scope_game), id: "s18.scope.game"),
                .init(value: .all, title: tr(.s18_scope_all), id: "s18.scope.all"),
            ], selection: scope
        ) { scope = $0 }
    }

    private func summary(_ count: Int) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            if scope == .game { Text(title).type(.heading).foregroundStyle(theme.text) }
            Text(tr(.s18_count, count)).type(.secondary).monospacedDigit().foregroundStyle(theme.secondaryText).layoutPriority(1)
        }
        .lineLimit(1)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("s18.count")
    }

    private func list(_ records: [PlayRecord]) -> some View {
        let dates = DateFormatter()
        dates.locale = localizer.locale
        dates.dateStyle = .short
        dates.timeStyle = .short
        dates.doesRelativeDateFormatting = true
        return ScrollView {
            LazyVStack(spacing: 0) {
                ForEach(records) { record in
                    RecordRow(record: record, showsSong: scope == .all, date: dates.string(from: Date(timeIntervalSince1970: Double(record.playedAt) / 1000)))
                    Hairline()
                }
            }
            .padding(.bottom, 28)
            .background(ScrollTuning())
        }
        .id(scope)
        .bottomFade()
        .accessibilityIdentifier("s18.list")
    }

    private func message(_ text: String, hint: String? = nil, button: String, id: String, action: @escaping () -> Void) -> some View {
        VStack(spacing: 16) {
            VStack(spacing: 6) {
                Text(text).type(.heading).foregroundStyle(theme.text)
                if let hint { Text(hint).type(.body).foregroundStyle(theme.secondaryText) }
            }
            .multilineTextAlignment(.center)
            Button(button, action: action).buttonStyle(.themed(.primary)).accessibilityIdentifier(id)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

private struct RecordRow: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    let record: PlayRecord
    let showsSong: Bool
    let date: String

    private var tight: Bool { layout.width < 750 }
    private var narrow: Bool { layout.stacked || dynamicTypeSize.isAccessibilitySize }

    var body: some View {
        Group {
            if narrow {
                VStack(alignment: .leading, spacing: 10) {
                    HStack(spacing: 12) {
                        identity
                        score
                    }
                    counts
                }
            } else {
                HStack(spacing: tight ? 12 : 20) {
                    identity
                    score
                    counts
                }
            }
        }
        .padding(.vertical, layout.roomy ? 12 : 10)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("s18.record")
    }

    private var identity: some View {
        HStack(spacing: 12) {
            if showsSong { CoverImage(record.songUri, size: 44) }
            VStack(alignment: .leading, spacing: 2) {
                if showsSong {
                    Text(record.label.displayTitle()).type(.body, weight: .medium).foregroundStyle(theme.text)
                    when.type(.secondary).foregroundStyle(theme.secondaryText)
                } else {
                    when.type(.body).foregroundStyle(theme.text)
                }
            }
            .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var when: some View {
        HStack(spacing: 10) {
            Text(date).monospacedDigit().minimumScaleFactor(0.75)
            Text(speedText(record.speed)).foregroundStyle(theme.secondaryText).layoutPriority(1)
        }
    }

    private var score: some View {
        HStack(spacing: 10) {
            Text(rankText(record.summary.rank))
                .foregroundStyle(theme.tint)
                .frame(minWidth: layout.scaled(28), alignment: .trailing)
                .accessibilityLabel("\(tr(.stat_rank)) \(rankText(record.summary.rank))")
            DigitText(scoreText(record.summary.score), style: .heading).foregroundStyle(theme.text)
        }
        .themeType(.heading)
        .fixedSize()
    }

    private var counts: some View {
        HStack(spacing: tight ? 6 : 12) {
            count(tr(.stat_max_combo), record.summary.maxCombo, theme.secondaryText, wide: true)
            count(tr(.s7_perfect), record.summary.perfect, theme.perfect.color)
            count(tr(.s7_great), record.summary.great, theme.great.color)
            count(tr(.s7_good), record.summary.good, theme.good.color)
            count(tr(.s7_miss), record.summary.miss, theme.miss.color)
        }
    }

    private func count(_ label: String, _ value: Int, _ color: Color, wide: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(label).themeType(.caption).foregroundStyle(color)
            Text(String(value)).themeType(.body).foregroundStyle(theme.text)
        }
        .lineLimit(1)
        .minimumScaleFactor(0.6)
        .frame(width: narrow ? nil : layout.scaled(wide ? 62 : 46), alignment: .leading)
        .frame(maxWidth: narrow ? .infinity : nil, alignment: .leading)
    }
}
