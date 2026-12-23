import RubatoKit
import RubatoRender
import SwiftUI

struct NoticeOverlay: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let notice: Notice?
    var alignment: Alignment = .bottomLeading
    var aboveActions = false
    let onDismiss: (Notice) -> Void

    var body: some View {
        ZStack(alignment: alignment) {
            Color.clear.allowsHitTesting(false)
            if let notice {
                bubble(notice)
                    .id(notice.id)
                    .transition(reduceMotion ? .opacity : .asymmetric(insertion: .opacity.combined(with: .offset(y: 16)), removal: .opacity))
                    .task(id: notice.id) {
                        let message = notice.message()
                        announce(message)
                        await pause(ms: Int(NoticeDuration.millis(message)))
                        if !Task.isCancelled { onDismiss(notice) }
                    }
            }
        }
        .padding(.horizontal, layout.margin)
        .padding(.bottom, layout.pageBottom + (aboveActions && layout.listAboveDetail ? layout.scaled(44) + 12 : 0))
        .animation(.easeOut(duration: 0.2), value: notice?.id)
    }

    private func bubble(_ notice: Notice) -> some View {
        Button { onDismiss(notice) } label: {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Image(systemName: notice.problem ? "exclamationmark.triangle.fill" : "checkmark.circle.fill")
                    .foregroundStyle(notice.problem ? theme.warning : theme.tint)
                    .accessibilityHidden(true)
                Text(notice.message())
                    .foregroundStyle(theme.text)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .type(.secondary, weight: .medium)
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .background {
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .fill(theme.floating)
                    .shadow(color: .black.opacity(0.22), radius: 16, y: 6)
            }
        }
        .buttonStyle(.plain)
        .frame(maxWidth: layout.stacked ? .infinity : min(520 * layout.scale, layout.width * 0.44), alignment: alignment.horizontal == .trailing ? .trailing : .leading)
        .fixedSize(horizontal: false, vertical: true)
        .accessibilityIdentifier("notice")
    }
}
