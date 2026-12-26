import RubatoKit
import SwiftUI
import UniformTypeIdentifiers

struct SongPickScreen: View {
    @Environment(\.openURL) private var openURL
    @State private var picking = false
    @ObservedObject var model: AppModel

    var body: some View {
        Held(model.songPick) { pick in
            Watching(pick) { pick in
                SongPickView(
                    mode: model.pickMode, content: content(pick), busy: model.loadingSong, query: Binding { pick.query } set: { pick.query = $0 },
                    onAllow: { Task { await pick.requestAccess() } },
                    onOpenSettings: { if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) } },
                    onPickFile: $picking.present, onPick: model.onSongPicked, onBack: model.closeSongPicker
                )
            }
            .task { await pick.load() }
        }
        .fileImporter(isPresented: $picking, allowedContentTypes: UTType.songs) { model.onSongFilePicked(try? $0.get()) }
    }

    private func content(_ pick: SongPickModel) -> SongPickContent {
        switch pick.access {
        case .notDetermined: .explain
        case .denied, .restricted: .denied
        case .authorized: pick.songs.map { $0.isEmpty ? .noSongs : .rows(pick.rows) } ?? .loading
        }
    }
}
