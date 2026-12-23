import RubatoEditing
import RubatoKit
import RubatoRender
import SwiftUI

struct RangePanel: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @ObservedObject var controller: EditorController
    @ObservedObject var song: SongPreview

    init(controller: EditorController) {
        self.controller = controller
        song = controller.whole
    }

    private var working: Bool { controller.extendProgress != nil }

    private var maxMs: Int64 {
        let state = controller.state
        return controller.songDurationLimit ?? max(state.chart.analyzed.map(\.endMs).max() ?? 0, state.rangeEndMs)
    }

    private func canApply(_ plan: RangePlan) -> Bool {
        switch plan {
        case .immediate, .needAnalysis: !working
        case .invalid, .unchanged, .noMusic: false
        }
    }

    var body: some View {
        let plan = controller.rangePlan
        let message = song.notice ?? controller.rangeMessage
        EditorPanelCard(id: "s31", onDismiss: controller.closePanel) {
            VStack(alignment: .leading, spacing: layout.roomy ? 16 : 8) {
                header(plan)
                selector
                if layout.stacked {
                    VStack(alignment: .leading, spacing: 12) {
                        status(plan)
                        song(expands: true)
                    }
                } else {
                    HStack(spacing: 16) {
                        status(plan).frame(maxWidth: .infinity, alignment: .leading)
                        song(expands: false)
                    }
                    .frame(minHeight: layout.scaled(44))
                }
            }
        }
        .onChange(of: message) { message in if let message { announce(message.text()) } }
    }

    private func header(_ plan: RangePlan) -> some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 1) {
                Text(tr(.s31_title)).type(.heading).foregroundStyle(theme.text).accessibilityAddTraits(.isHeader)
                Text(tr(.s31_original, clock(controller.state.rangeStartMs), clock(controller.state.rangeEndMs)))
                    .type(.caption)
                    .monospacedDigit()
                    .foregroundStyle(theme.secondaryText)
            }
            .lineLimit(1)
            Spacer(minLength: 0)
            Button(tr(.common_cancel), action: controller.closePanel)
                .buttonStyle(.themed(.secondary))
                .accessibilityIdentifier("s31.cancel")
            Button(tr(.s31_apply), action: controller.applyRange)
                .buttonStyle(.themed(.primary))
                .disabled(!canApply(plan))
                .keyboardShortcut(.defaultAction)
                .accessibilityIdentifier("s31.apply")
        }
    }

    @ViewBuilder
    private var selector: some View {
        let selector = RangeSelector(
            id: "s31", maxMs: maxMs, startMs: controller.draftStartMs, endMs: controller.draftEndMs, waveform: song.waveform, enabled: !working
        ) { start, end in
            controller.stopPreview()
            controller.draftStartMs = start
            controller.draftEndMs = end
        }
        if layout.stacked {
            selector.fixedSize(horizontal: false, vertical: true)
        } else {
            selector.frame(height: layout.roomy ? layout.scaled(170) : 122)
        }
    }

    @ViewBuilder
    private func status(_ plan: RangePlan) -> some View {
        if let progress = controller.extendProgress {
            VStack(alignment: .leading, spacing: 6) {
                Text(tr(.s31_progress, progress.segment + 1, progress.total)).type(.secondary).monospacedDigit().foregroundStyle(theme.text)
                ProgressTrack(value: (Double(progress.segment) + Double(progress.fraction)) / Double(max(progress.total, 1)))
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.updatesFrequently)
            .accessibilityIdentifier("s31.progress")
        } else if let message = song.notice ?? controller.rangeMessage {
            WarningLine(message.text()).accessibilityIdentifier("s31.message")
        } else if case .invalid = plan {
            WarningLine(describeRange(plan).text()).accessibilityIdentifier("s31.plan")
        } else {
            Text(describeRange(plan).text())
                .type(.secondary)
                .monospacedDigit()
                .foregroundStyle(theme.text)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityIdentifier("s31.plan")
        }
    }

    @ViewBuilder
    private func song(expands: Bool) -> some View {
        if !controller.hasMusic {
            Button(tr(.s8_reassign), action: controller.requestReassign)
                .buttonStyle(.themed(.secondary, expands: expands))
                .accessibilityIdentifier("s31.reassign")
        } else if let progress = song.progress {
            VStack(alignment: .leading, spacing: 6) {
                Text(tr(.s31_reading_song, Int(progress * 100)))
                    .type(.caption)
                    .monospacedDigit()
                    .foregroundStyle(theme.secondaryText)
                    .fixedSize(horizontal: false, vertical: true)
                ProgressTrack(value: Double(progress), height: 4)
            }
            .frame(maxWidth: expands ? .infinity : 270 * layout.scale)
            .accessibilityElement(children: .combine)
        } else if song.tooLong {
            Text(tr(.s31_no_wave))
                .type(.caption)
                .foregroundStyle(theme.secondaryText)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: expands ? .infinity : 270 * layout.scale, alignment: .leading)
        } else {
            if expands {
                VStack(spacing: 8) { listenButtons(expands: true) }
            } else {
                HStack(spacing: 10) { listenButtons(expands: false) }
            }
        }
    }

    @ViewBuilder
    private func listenButtons(expands: Bool) -> some View {
        listen(.start, expands: expands)
        listen(.end, expands: expands)
    }

    private func listen(_ which: RangePreview, expands: Bool) -> some View {
        let playing = song.previewing == which
        return Button { controller.togglePreview(which) } label: {
            Label {
                Text(tr(playing ? .s31_preview_stop : which == .start ? .s31_preview_start : .s31_preview_end))
            } icon: {
                SwapSymbol(name: playing ? "stop.fill" : "play.fill")
            }
        }
        .buttonStyle(.themed(.secondary, expands: expands))
        .fixedSize(horizontal: !expands, vertical: false)
        .disabled(!song.canPreview || working)
        .accessibilityIdentifier(which == .start ? "s31.previewStart" : "s31.previewEnd")
    }
}
