import RubatoKit
import RubatoRender
import SwiftUI

struct MismatchDialog: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @ScaledMetric(relativeTo: .subheadline) private var labelWidth: CGFloat = 52
    let mismatch: SongMismatch
    let levelTitle: String?
    let levelMs: Int64
    let pickedTitle: String?
    let pickedMs: Int64
    let onUse: () -> Void
    let onOther: () -> Void

    var body: some View {
        ThemedDialog(title: tr(title), id: "s16", onDismiss: onOther) {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 16) {
                        if !layout.stacked { Color.clear.frame(width: labelWidth, height: 1) }
                        column(tr(.s16_col_level))
                        column(tr(.s16_col_picked))
                    }
                    .type(.secondary)
                    row(tr(.s1_sort_title), levelTitle ?? tr(.s16_no_title), pickedTitle ?? tr(.s16_no_title), differs: mismatch.titleDiffers)
                    row(tr(.s3_length), clock(levelMs), clock(pickedMs), differs: mismatch.durationDiffers)
                }
                Text(tr(.s16_warning)).fixedSize(horizontal: false, vertical: true)
            }
        } actions: {
            Button(tr(.common_other_song), action: onOther)
                .buttonStyle(.themed(.primary))
                .accessibilityIdentifier("s16.other")
            Button(tr(.s16_use_anyway), action: onUse)
                .buttonStyle(.themed(.secondary))
                .accessibilityIdentifier("s16.use")
        }
    }

    private var title: StringKey {
        if mismatch.soundDiffers { return .s16_title_sound }
        return mismatch.titleDiffers ? .s16_title_song : .s16_title_length
    }

    private func row(_ label: String, _ level: String, _ picked: String, differs: Bool) -> some View {
        Group {
            if layout.stacked {
                VStack(alignment: .leading, spacing: 2) {
                    Text(label).type(.secondary)
                    HStack(alignment: .firstTextBaseline, spacing: 16) { values(level, picked, differs: differs) }
                }
            } else {
                HStack(alignment: .firstTextBaseline, spacing: 16) {
                    Text(label).type(.secondary).lineLimit(1).minimumScaleFactor(0.7).frame(width: labelWidth, alignment: .leading)
                    values(level, picked, differs: differs)
                }
            }
        }
        .monospacedDigit()
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder
    private func values(_ level: String, _ picked: String, differs: Bool) -> some View {
        column(level).foregroundStyle(theme.text)
        column(picked).type(.body, weight: differs ? .semibold : .regular).foregroundStyle(differs ? theme.warning : theme.text)
    }

    private func column(_ text: String) -> some View {
        Text(text)
            .lineLimit(4)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}
