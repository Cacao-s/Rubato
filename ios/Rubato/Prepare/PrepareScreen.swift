import RubatoKit
import SwiftUI

struct PrepareScreen: View {
    @ObservedObject var model: AppModel

    var body: some View {
        Held(model.prepare) { state in
            Watching(state, content: content)
        }
    }

    private func content(_ state: PrepareState) -> some View {
        let game = state.game
        return PrepareView(
            game: game, best: state.bestRec,
            chartChanged: state.bestRec.map { ChartChanged.isChanged(scoreChartRev: $0.scoreChartRev, gameChartRev: game.chartRev) } ?? false,
            progress: state.progress, loaded: state.loaded, hasMusic: state.hasMusic, output: state.output, offsetMs: state.offsetMs,
            callNotice: state.callNotice, alert: state.alerts.first,
            actions: PrepareActions(
                back: { model.go(.games) }, retry: model.retryPrepare, reassign: { model.openReassignPicker(game.id) },
                playWithoutMusic: model.acceptMissingMusic, calibrate: { model.go(.calibrate) }, skipCalibration: model.skipCalibration,
                edit: { model.openEditor(game.id) }, testTouch: { model.go(.touchTest) }, playAnyway: model.acceptTouchLimit))
    }
}
