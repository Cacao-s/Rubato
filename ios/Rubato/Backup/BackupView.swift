import RubatoKit
import RubatoRender
import SwiftUI

struct BackupView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let gameCount: Int?
    let lastExport: String?
    let busy: Bool
    let onExport: () -> Void
    let onPick: () -> Void
    let onBack: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 24 : 8) {
            PageHeader(tr(.s13_title), id: "s13", onBack: onBack)
            FadingScroll {
                TwoColumns {
                    side(.s13_export_title) {
                        if let gameCount { Text(gameCount == 0 ? tr(.s13_export_body_empty) : tr(.s13_export_body, gameCount)).foregroundStyle(theme.text) }
                        Text(tr(.s13_export_excludes))
                        Text(lastExport.map { tr(.s13_last_export, $0) } ?? tr(.s13_never_exported)).monospacedDigit()
                    } button: {
                        Button(tr(.s13_export_button), action: onExport)
                            .buttonStyle(.themed(.primary))
                            .accessibilityIdentifier("s13.export")
                    }
                } trailing: {
                    side(.s13_restore_title) {
                        Text(tr(.s13_restore_body)).foregroundStyle(theme.text)
                        if let gameCount, gameCount > 0 { Text(tr(.s13_restore_replaces, gameCount)) }
                    } button: {
                        Button(tr(.s13_pick_backup), action: onPick)
                            .buttonStyle(.themed(.secondary))
                            .accessibilityIdentifier("s13.pick")
                        if busy { ProgressView().tint(theme.tint) }
                    }
                }
                .padding(.bottom, 12)
            }
        }
        .pagePadding()
    }

    private func side(_ title: StringKey, @ViewBuilder text: () -> some View, @ViewBuilder button: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr(title)).type(.heading).foregroundStyle(theme.text).accessibilityAddTraits(.isHeader)
            VStack(alignment: .leading, spacing: 8) { text() }
                .type(.body)
                .foregroundStyle(theme.secondaryText)
                .fixedSize(horizontal: false, vertical: true)
            HStack(spacing: 14) { button() }
                .disabled(busy)
                .padding(.top, 6)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(18)
        .background(theme.panel, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    }
}

struct RestoreDialog: View {
    @Environment(\.appTheme) private var theme
    let backupCount: Int
    let exportedAt: String?
    let currentCount: Int
    let busy: Bool
    let onRestore: () -> Void
    let onExportFirst: () -> Void
    let onCancel: () -> Void

    var body: some View {
        ThemedDialog(title: tr(.s13_confirm_title), id: "s13.confirm", onDismiss: { if !busy { onCancel() } }) {
            VStack(alignment: .leading, spacing: 8) {
                Text(exportedAt.map { tr(.s13_confirm_backup, backupCount, $0) } ?? tr(.s13_confirm_backup_unknown, backupCount))
                Text(tr(.s13_confirm_current, currentCount)).foregroundStyle(theme.text)
            }
            .monospacedDigit()
            .fixedSize(horizontal: false, vertical: true)
        } actions: {
            Group {
                Button(tr(.common_cancel), action: onCancel).buttonStyle(.themed(.plain)).accessibilityIdentifier("s13.cancel")
                Button(tr(.s13_export_first), action: onExportFirst).buttonStyle(.themed(.secondary)).accessibilityIdentifier("s13.exportFirst")
                Button(tr(.s13_restore_button), role: .destructive, action: onRestore)
                    .buttonStyle(.themed(.destructive))
                    .accessibilityIdentifier("s13.restore")
            }
            .disabled(busy)
        }
    }
}
