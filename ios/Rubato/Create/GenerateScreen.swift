import RubatoKit
import SwiftUI

struct GenerateScreen: View {
    @ObservedObject var model: AppModel

    var body: some View {
        Held(model.song) { song in
            ZStack { content(song) }
                .animation(.easeOut(duration: 0.22), value: phase)
        }
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
    }

    private var phase: Int {
        switch model.generation {
        case .idle, .running: 0
        case .done: 1
        case .failed: 2
        }
    }

    @ViewBuilder
    private func content(_ song: SongInfo) -> some View {
        let title = song.title ?? tr(.common_untitled)
        let start = model.rangeStartMs
        let end = start + model.rangeLengthMs
        switch model.generation {
        case .idle:
            GenerateRunningView(title: title, range: clockRange(start, end), stage: .decode, progress: 0, onCancel: model.cancelGenerate)
        case .running(let stage, let progress):
            GenerateRunningView(title: title, range: clockRange(start, end), stage: stage, progress: progress, onCancel: model.cancelGenerate)
        case .done(let generated):
            let id = model.createdGameId
            GenerateDoneView(
                songUri: song.uri, title: title, difficulty: generated.song.difficulty, tap: generated.counts.tap, hold: generated.counts.hold,
                line: generated.counts.line, startMs: start, endMs: end, modelProblems: generated.modelProblems, onGames: { model.go(.games) },
                onEdit: id.map { id in { model.openEditor(id) } }, onPlay: id.map { id in { model.openPrepare(id) } })
        case .failed(let message, let retryRange):
            GenerateFailedView(
                message: message.text(), canRetryRange: retryRange, onOtherSong: { model.openSongPicker(.newGame) }, onOtherRange: { model.go(.range) },
                onRetry: model.startGenerate, onBack: { model.go(.range) })
        }
    }
}
