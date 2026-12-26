import RubatoKit
import SwiftUI

struct GamesScreen: View {
    @State private var importing = false
    @ObservedObject var model: AppModel
    let onSettings: (SettingsPage?) -> Void

    var body: some View {
        GamesView(
            games: model.list, missing: model.missingIds, selectedId: model.selectedId, sort: model.sort, loaded: model.listLoaded, failed: model.listError,
            busy: model.loadingSong, defaultSpeed: model.settingsState.game.speed,
            actions: GamesActions(
                add: { model.openSongPicker(.newGame) }, importLevel: $importing.present, restore: { onSettings(.backup) }, settings: { onSettings(nil) },
                retry: model.reload, sort: model.chooseSort, select: { model.selectedId = $0 }, start: model.openPrepare, edit: model.openEditor,
                share: model.openShare, records: model.openRecords, setSpeed: model.setSpeed, delete: model.deleteGame, reassign: model.openReassignPicker)
        )
        .fileImporter(isPresented: $importing, allowedContentTypes: [.rubatoLevel]) { model.onLevelFilePicked(try? $0.get()) }
    }
}
