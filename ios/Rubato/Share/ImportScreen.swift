import RubatoKit
import SwiftUI

struct ImportScreen: View {
    @ObservedObject var model: AppModel

    var body: some View {
        Held(model.importDraft) { draft in
            Watching(draft, content: content)
        }
    }

    private func content(_ draft: ImportDraft) -> some View {
        let level = draft.level
        let derived = draft.derived
        return ImportView(
            level: .init(
                title: name(level.song.title, level.song.fileName), artist: level.song.artist, durationMs: level.song.durationMs,
                startMs: level.rangeStartMs, endMs: level.rangeEndMs, difficulty: derived.difficulty, maxSimul: derived.maxSimul, tap: derived.tap,
                hold: derived.hold, line: derived.line),
            picked: draft.song.map {
                .init(uri: $0.uri, title: name($0.title, $0.fileName), durationMs: $0.durationMs, matches: draft.mismatch == nil)
            }, sameSongTitle: draft.sameSongTitle, imported: draft.createdId != nil, busy: draft.busy, onPickSong: model.openImportSongPicker,
            onImport: { model.confirmImport(withSong: $0) }, onPlay: { if let id = draft.createdId { model.importedPlay(id) } }, onBack: model.closeImport)
    }

    private func name(_ title: String?, _ fileName: String?) -> String? {
        title ?? fileName.map { ($0 as NSString).deletingPathExtension }
    }
}
