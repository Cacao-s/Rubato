import PhotosUI
import RubatoKit
import SwiftUI

struct BackgroundScreen: View {
    @State private var picking = false
    @ObservedObject var background: BackgroundModel
    @ObservedObject var settings: SettingsState
    let onBack: () -> Void

    var body: some View {
        BackgroundView(
            picture: background.preview, loaded: background.loaded, busy: background.busy, failed: background.failed, settings: settings.game.background,
            onChange: settings.setBackground, onPick: { picking = true }, onRemove: { Task { await background.remove() } }, onBack: onBack
        )
        .task { await background.loadPreview() }
        .onDisappear(perform: background.forgetFailure)
        .sheet(isPresented: $picking) {
            PhotoPicker { photo in
                picking = false
                if let photo { Task { await background.choose(await photo()) } }
            }
            .ignoresSafeArea()
        }
    }
}

private struct PhotoPicker: UIViewControllerRepresentable {
    /// Nil when nothing was chosen.
    let onPick: ((() async -> Data?)?) -> Void

    func makeUIViewController(context: Context) -> PHPickerViewController {
        var configuration = PHPickerConfiguration()
        configuration.filter = .images
        configuration.preferredAssetRepresentationMode = .current
        let picker = PHPickerViewController(configuration: configuration)
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ picker: PHPickerViewController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(onPick: onPick) }

    final class Coordinator: NSObject, PHPickerViewControllerDelegate {
        private let onPick: ((() async -> Data?)?) -> Void

        init(onPick: @escaping ((() async -> Data?)?) -> Void) { self.onPick = onPick }

        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
            guard let provider = results.first?.itemProvider else { return onPick(nil) }
            onPick {
                await withCheckedContinuation { done in
                    provider.loadDataRepresentation(forTypeIdentifier: UTType.image.identifier) { data, _ in done.resume(returning: data) }
                }
            }
        }
    }
}
