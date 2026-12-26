import RubatoKit
import RubatoRender
import SwiftUI

struct RangeView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let song: SongInfo
    let startMs: Int64
    let endMs: Int64
    let waveform: [Float]?
    let readProgress: Double?
    let noWaveform: Bool
    let canPreview: Bool
    let previewing: RangePreview?
    var previewNotice: String?
    let problem: StringKey?
    let onChange: (Int64, Int64) -> Void
    let onPreview: (RangePreview) -> Void
    let onOtherSong: () -> Void
    let onCreate: () -> Void
    let onBack: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 20 : 8) {
            PageHeader(tr(.s3_title), id: "s3", onBack: onBack) {
                if layout.width >= 360 { otherSong(expands: false) }
            }
            songLine
            if layout.width < 360 { otherSong(expands: true) }
            RangeSelector(id: "s3", maxMs: song.durationMs, startMs: startMs, endMs: endMs, waveform: waveform, onChange: onChange)
            status
            Spacer(minLength: 0).layoutPriority(-1)
            footer
        }
        .pagePadding()
    }

    private func otherSong(expands: Bool) -> some View {
        Button(tr(.common_other_song), action: onOtherSong)
            .buttonStyle(.themed(.secondary, expands: expands))
            .accessibilityIdentifier("s3.otherSong")
    }

    private var songLine: some View {
        HStack(spacing: 12) {
            CoverImage(song.uri, size: layout.roomy ? 72 : 36)
            VStack(alignment: .leading, spacing: 1) {
                Text(song.title ?? tr(.common_untitled)).type(.body, weight: .medium).foregroundStyle(theme.text)
                HStack(spacing: 14) {
                    if let artist = song.artist { Text(artist) }
                    Text(tr(.s3_full_length, clock(song.durationMs))).monospacedDigit().layoutPriority(1)
                }
                .type(.secondary)
                .foregroundStyle(theme.secondaryText)
            }
            .lineLimit(1)
        }
        .accessibilityElement(children: .combine)
    }

    private var status: some View {
        VStack(alignment: .leading, spacing: 4) {
            Fitting {
                HStack(spacing: 16) {
                    range
                    Spacer(minLength: 0)
                    reading
                }
            } narrow: {
                VStack(alignment: .leading, spacing: 4) {
                    range
                    reading
                }
            }
            if let previewNotice { WarningLine(previewNotice).accessibilityIdentifier("s3.previewNotice") }
        }
        .type(.secondary)
        .foregroundStyle(theme.secondaryText)
        .fixedSize(horizontal: false, vertical: true)
        .onChange(of: previewNotice) { if let notice = $0 { announce(notice) } }
    }

    @ViewBuilder
    private var range: some View {
        if let problem {
            Label(tr(problem), systemImage: "exclamationmark.triangle.fill")
                .foregroundStyle(theme.warning)
                .accessibilityIdentifier("s3.problem")
        } else {
            Text(tr(.s3_range_summary, clock(startMs), clock(endMs))).monospacedDigit()
        }
    }

    @ViewBuilder
    private var reading: some View {
        if let readProgress {
            Text(tr(.s31_reading_song, Int(readProgress * 100))).monospacedDigit()
        } else if noWaveform {
            Text(tr(.s31_no_wave))
        }
    }

    private var footer: some View {
        Fitting {
            HStack(spacing: 10) {
                previewButton(.start, expands: false)
                previewButton(.end, expands: false)
                Spacer(minLength: 16)
                create(expands: false)
            }
        } narrow: {
            VStack(spacing: 10) {
                Fitting {
                    HStack(spacing: 10) { previewButtons }
                } narrow: {
                    VStack(spacing: 10) { previewButtons }
                }
                create(expands: true)
            }
        }
    }

    @ViewBuilder
    private var previewButtons: some View {
        previewButton(.start, expands: true)
        previewButton(.end, expands: true)
    }

    private func create(expands: Bool) -> some View {
        Button(tr(.s3_create), action: onCreate)
            .buttonStyle(.themed(.primary, expands: expands))
            .disabled(problem != nil)
            .accessibilityIdentifier("s3.create")
    }

    private func previewButton(_ which: RangePreview, expands: Bool) -> some View {
        Button { onPreview(which) } label: { ListenLabel(which: which, playing: previewing == which) }
        .buttonStyle(.themed(.secondary, expands: expands))
        .disabled(!canPreview)
        .accessibilityIdentifier(which == .start ? "s3.previewStart" : "s3.previewEnd")
    }
}

/// As wide playing as not, so that nothing moves under the finger.
struct ListenLabel: View {
    let which: RangePreview
    let playing: Bool

    var body: some View {
        Label {
            ZStack(alignment: .leading) {
                Text(tr(.s31_preview_stop)).opacity(playing ? 1 : 0).accessibilityHidden(!playing)
                Text(tr(which == .start ? .s31_preview_start : .s31_preview_end)).opacity(playing ? 0 : 1).accessibilityHidden(playing)
            }
        } icon: {
            SwapSymbol(name: playing ? "stop.fill" : "play.fill")
        }
    }
}
