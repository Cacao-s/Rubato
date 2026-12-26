import RubatoKit
import RubatoRender
import SwiftUI

struct BackupView: View {
    struct Auto {
        let isOn: Bool
        let status: AutoBackup.Status?
        /// Newest first.
        let backups: [CloudBackup]
        let onToggle: (Bool) -> Void
        let onRestore: (CloudBackup) -> Void
    }

    private static let shownBackups = 4

    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    var auto: Auto?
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
                    VStack(spacing: 14) {
                        if let auto { automatic(auto) }
                        export
                    }
                } trailing: {
                    restore
                }
                .padding(.bottom, 12)
            }
        }
        .pagePadding()
    }

    private func automatic(_ auto: Auto) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Toggle(isOn: Binding { auto.isOn } set: { auto.onToggle($0) }) {
                Text(tr(.s13_auto_toggle)).type(.heading).foregroundStyle(theme.text).fixedSize(horizontal: false, vertical: true)
            }
            .tint(theme.tint)
            .accessibilityIdentifier("s13.auto")
            Text(tr(.s13_auto_body)).type(.body).foregroundStyle(theme.secondaryText).fixedSize(horizontal: false, vertical: true)
            if let status = auto.status { line(status) }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(18)
        .background(theme.panel, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    }

    @ViewBuilder
    private func line(_ status: AutoBackup.Status) -> some View {
        switch status {
        case .off: EmptyView()
        case .never: Text(tr(.s13_auto_never)).type(.body).foregroundStyle(theme.text)
        case .noCloud: WarningLine(tr(.s13_auto_no_cloud))
        case .failed, .saved(_, .failed): WarningLine(tr(.s13_auto_failed))
        case .saved(_, .full): WarningLine(tr(.s13_auto_full))
        case .saved(let atMs, .waiting): saved(.s13_auto_waiting, atMs)
        case .saved(let atMs, .done): saved(.s13_auto_saved, atMs)
        }
    }

    private func saved(_ key: StringKey, _ atMs: Int64) -> some View {
        Text(tr(key, backupTime(atMs)))
            .type(.body)
            .monospacedDigit()
            .foregroundStyle(theme.text)
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityIdentifier("s13.autoSaved")
    }

    private var export: some View {
        side(.s13_export_title) {
            if let gameCount { Text(gameCount == 0 ? tr(.s13_export_body_empty) : tr(.s13_export_body, gameCount)).foregroundStyle(theme.text) }
            Text(tr(.s13_export_excludes))
            Text(lastExport.map { tr(.s13_last_export, $0) } ?? tr(.s13_never_exported)).monospacedDigit()
        } button: {
            Button(tr(.s13_export_button), action: onExport)
                .buttonStyle(.themed(auto == nil ? .primary : .secondary))
                .accessibilityIdentifier("s13.export")
        }
    }

    private var restore: some View {
        side(.s13_restore_title) {
            Text(tr(.s13_restore_body)).foregroundStyle(theme.text)
            if let gameCount, gameCount > 0 { Text(tr(.s13_restore_replaces, gameCount)) }
            if let auto, !auto.backups.isEmpty { cloud(Array(auto.backups.prefix(Self.shownBackups)), auto.onRestore) }
        } button: {
            Button(tr(.s13_pick_backup), action: onPick)
                .buttonStyle(.themed(.secondary))
                .accessibilityIdentifier("s13.pick")
            if busy { ProgressView().tint(theme.tint) }
        }
    }

    private func cloud(_ backups: [CloudBackup], _ onRestore: @escaping (CloudBackup) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(tr(.s13_cloud_title)).type(.secondary, weight: .medium).accessibilityAddTraits(.isHeader).padding(.top, 8)
            ForEach(backups) { backup in
                ActionRow(
                    title: backup.isMine ? tr(.s13_cloud_mine) : tr(.s13_cloud_other, backup.device), detail: backupTime(backup.changedAtMs),
                    systemImage: "arrow.counterclockwise", id: backup.isMine ? "s13.cloud.mine" : "s13.cloud.other"
                ) { onRestore(backup) }
                if backup != backups.last { Hairline() }
            }
        }
        .disabled(busy)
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

func backupTime(_ ms: Int64) -> String {
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "en_US_POSIX")
    formatter.dateFormat = "yyyy-MM-dd HH:mm"
    return formatter.string(from: Date(timeIntervalSince1970: Double(ms) / 1000))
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
