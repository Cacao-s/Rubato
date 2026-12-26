import RubatoKit
import SwiftUI

struct BackupScreen: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var saving: ExportedFile?
    @State private var picking = false
    @ObservedObject var backup: BackupModel
    let onBack: () -> Void

    var body: some View {
        ZStack {
            Group {
                if let auto = backup.auto { Watching(auto) { page(automatic($0)) } } else { page(nil) }
            }
            .accessibilityHidden(backup.candidate != nil)
            .environment(\.swipesBack, backup.candidate == nil)
            .fileImporter(isPresented: $picking, allowedContentTypes: [.rubatoBackup]) { result in
                Task { await backup.pick(try? result.get()) }
            }
            if let candidate = backup.candidate {
                RestoreDialog(
                    backupCount: candidate.gameCount, exportedAt: candidate.exportedAt.map(backupTime), currentCount: backup.gameCount ?? 0, busy: backup.busy,
                    onRestore: { Task { await backup.restore() } }, onExportFirst: export, onCancel: backup.cancelRestore
                )
                .dialogTransition(reduceMotion)
            }
            NoticeOverlay(notice: backup.notice, alignment: .bottomTrailing, onDismiss: backup.dismissNotice)
        }
        .animation(.easeOut(duration: 0.2), value: backup.candidate)
        .fileExporter(
            isPresented: Binding { saving != nil } set: { if !$0 { saving = nil } }, document: saving, contentType: .rubatoBackup, defaultFilename: saving?.name
        ) { result in
            switch result {
            case .success: backup.exportFinished()
            case .failure(let error): backup.exportFinished(error)
            }
        }
        .task { await backup.load() }
        .task { await backup.auto?.watch() }
    }

    private func page(_ auto: BackupView.Auto?) -> some View {
        BackupView(
            auto: auto, gameCount: backup.gameCount, lastExport: backup.lastExport.map(backupTime), busy: backup.busy, onExport: export,
            onPick: $picking.present, onBack: onBack)
    }

    private func automatic(_ auto: AutoBackup) -> BackupView.Auto {
        .init(
            isOn: auto.isOn, status: auto.status, backups: auto.backups, onToggle: auto.setOn,
            onRestore: { chosen in Task { await backup.pick(chosen.url) } })
    }

    private func export() {
        Task { if let url = await backup.exportFile() { saving = ExportedFile(name: url.lastPathComponent, source: .file(url)) } }
    }
}
