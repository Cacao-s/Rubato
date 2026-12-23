import RubatoKit
import SwiftUI

struct ShareLevelDialog: View {
    @State private var busy = false
    @State private var shared: URL?
    @State private var saving: ExportedFile?
    @ObservedObject var model: AppModel
    let game: GameListItem

    var body: some View {
        ShareDialog(title: game.displayTitle(), busy: busy, onSend: send, onSave: save, onDismiss: model.closeShare)
            .background {
                ActivityPresenter(url: shared) {
                    shared = nil
                    model.closeShare()
                }
            }
            .fileExporter(
                isPresented: Binding { saving != nil } set: { if !$0 { saving = nil } }, document: saving, contentType: .rubatoLevel, defaultFilename: saving?.name
            ) { result in
                switch result {
                case .success: model.levelSaved()
                case .failure(let error): model.levelSaved(error)
                }
            }
    }

    private func send() {
        run { shared = await model.shareURL(game.id) }
    }

    private func save() {
        run { if let level = await model.levelFile(game.id) { saving = ExportedFile(name: level.fileName, source: .bytes(level.bytes)) } }
    }

    private func run(_ work: @escaping @MainActor () async -> Void) {
        guard !busy else { return }
        busy = true
        Task {
            await work()
            busy = false
        }
    }
}
