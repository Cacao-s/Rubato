import RubatoKit
import SwiftUI

struct RangeScreen: View {
    @ObservedObject var model: AppModel

    var body: some View {
        Held(model.song) { song in
            Held(model.songPreview) { preview in
                Watching(preview) { content(song, $0) }
            }
        }
    }

    private func content(_ song: SongInfo, _ preview: SongPreview) -> some View {
        let start = model.rangeStartMs
        let end = start + model.rangeLengthMs
        return RangeView(
            song: song, startMs: start, endMs: end, waveform: preview.waveform, readProgress: preview.progress.map(Double.init),
            noWaveform: preview.unreadable, canPreview: preview.canPreview, previewing: preview.previewing, previewNotice: preview.notice?.text(), problem: problem,
            onChange: { start, end in
                preview.stop()
                model.rangeStartMs = start
                model.rangeLengthMs = end - start
            },
            onPreview: { preview.toggle($0, startMs: start, endMs: end) }, onOtherSong: { model.openSongPicker(.newGame) },
            onCreate: model.startGenerate, onBack: { model.go(.games) })
    }

    private var problem: StringKey? {
        if model.rangeLengthMs < AppModel.minLengthMs { return .s31_problem_too_short }
        if model.rangeLengthMs > AppModel.maxLengthMs { return .s31_problem_too_long }
        return nil
    }
}
