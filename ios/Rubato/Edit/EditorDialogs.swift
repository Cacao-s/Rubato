import RubatoKit
import RubatoRender
import SwiftUI

struct EditorDialogs: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject var controller: EditorController

    var body: some View {
        ZStack {
            if let mismatch = controller.songMismatch {
                OtherSongDialog(mismatch: mismatch, onUse: controller.keepMismatchedSong, onOther: controller.requestReassign)
                    .dialogTransition(reduceMotion)
            } else if controller.showDraftDialog, let draft = controller.pendingDraft {
                DraftDialog(savedAtMs: draft.savedAtMs, onResume: controller.resumeDraft, onDiscard: controller.discardDraft)
                    .dialogTransition(reduceMotion)
            }
            if controller.showExitDialog {
                ExitDialog(
                    canSave: controller.canSave, onDiscard: controller.discardAndLeave, onCancel: controller.dismissExitDialog,
                    onSave: controller.saveAndLeave
                )
                .dialogTransition(reduceMotion)
            }
        }
        .animation(.easeOut(duration: 0.2), value: [controller.songMismatch != nil, controller.showDraftDialog, controller.showExitDialog])
    }
}

extension EditorController {
    var dialogOpen: Bool { songMismatch != nil || showDraftDialog || showExitDialog }
}

private struct ExitDialog: View {
    let canSave: Bool
    let onDiscard: () -> Void
    let onCancel: () -> Void
    let onSave: () -> Void

    var body: some View {
        ThemedDialog(title: tr(.s32_title), id: "s32", onDismiss: onCancel) {
            VStack(alignment: .leading, spacing: 10) {
                Text(tr(.s32_body)).fixedSize(horizontal: false, vertical: true)
                if !canSave { WarningLine(tr(.s32_need_note)) }
            }
        } actions: {
            Button(tr(.s32_discard), action: onDiscard)
                .buttonStyle(.themed(.destructive))
                .accessibilityIdentifier("s32.discard")
            Button(tr(.common_cancel), action: onCancel)
                .buttonStyle(.themed(.secondary))
                .keyboardShortcut(.cancelAction)
                .accessibilityIdentifier("s32.cancel")
            Button(tr(.s32_save_leave), action: onSave)
                .buttonStyle(.themed(.primary))
                .keyboardShortcut(.defaultAction)
                .disabled(!canSave)
                .accessibilityIdentifier("s32.save")
        }
    }
}

private struct DraftDialog: View {
    let savedAtMs: Int64
    let onResume: () -> Void
    let onDiscard: () -> Void

    private var savedAt: String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "M/d HH:mm"
        return formatter.string(from: Date(timeIntervalSince1970: Double(savedAtMs) / 1000))
    }

    var body: some View {
        ThemedDialog(title: tr(.s33_title, savedAt), id: "s33", onDismiss: {}) {
            Text(tr(.s33_body))
        } actions: {
            Button(tr(.s33_discard), action: onDiscard)
                .buttonStyle(.themed(.destructive))
                .accessibilityIdentifier("s33.discard")
            Button(tr(.s33_resume), action: onResume)
                .buttonStyle(.themed(.primary))
                .keyboardShortcut(.defaultAction)
                .accessibilityIdentifier("s33.resume")
        }
    }
}

private struct OtherSongDialog: View {
    let mismatch: EditorSongMismatch
    let onUse: () -> Void
    let onOther: () -> Void

    var body: some View {
        ThemedDialog(title: tr(mismatch.mismatch.titleDiffers ? .s16_title_song : .s16_title_length), id: "s16", onDismiss: {}) {
            VStack(alignment: .leading, spacing: 8) {
                Text(tr(.s16_old, mismatch.recordedTitle ?? tr(.s16_no_title), clock(mismatch.recordedDurationMs)))
                Text(tr(.s16_current, mismatch.foundTitle ?? tr(.s16_no_title), clock(mismatch.foundDurationMs)))
                Text(tr(.s16_warning))
            }
            .monospacedDigit()
            .fixedSize(horizontal: false, vertical: true)
        } actions: {
            Button(tr(.common_other_song), action: onOther)
                .buttonStyle(.themed(.primary))
                .accessibilityIdentifier("s16.other")
            Button(tr(.s16_use_anyway), action: onUse)
                .buttonStyle(.themed(.secondary))
                .accessibilityIdentifier("s16.use")
        }
    }
}
