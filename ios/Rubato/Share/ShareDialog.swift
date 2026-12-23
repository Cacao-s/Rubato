import RubatoKit
import RubatoRender
import SwiftUI

struct ShareDialog: View {
    let title: String
    let busy: Bool
    let onSend: () -> Void
    let onSave: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        ThemedDialog(title: tr(.s12_share_title, title), id: "s12.share", onDismiss: onDismiss) {
            Text(tr(.s12_share_body)).fixedSize(horizontal: false, vertical: true)
        } actions: {
            Button(tr(.common_cancel), action: onDismiss)
                .buttonStyle(.themed(.plain))
                .accessibilityIdentifier("s12.cancel")
            Button(tr(.s12_save_file), action: onSave)
                .buttonStyle(.themed(.secondary))
                .disabled(busy)
                .accessibilityIdentifier("s12.save")
            Button(action: onSend) { Label(tr(.s12_send), systemImage: "square.and.arrow.up") }
                .buttonStyle(.themed(.primary))
                .disabled(busy)
                .accessibilityIdentifier("s12.send")
        }
    }
}
