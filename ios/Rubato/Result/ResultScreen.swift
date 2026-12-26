import RubatoKit
import SwiftUI

struct ResultScreen: View {
    @ObservedObject var model: AppModel

    var body: some View {
        Held(model.result) { result in
            ResultView(
                songUri: result.songUri, title: result.song.title ?? tr(.common_untitled), artist: result.song.artist, difficulty: result.song.difficulty,
                speed: result.song.speed, summary: result.summary, best: result.best, onGames: { model.go(.games) }, onEdit: result.gameId.map { id in { model.openEditor(id) } },
                onReplay: model.replay)
        }
    }
}
