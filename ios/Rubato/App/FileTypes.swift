import SwiftUI
import UniformTypeIdentifiers

extension UTType {
    static let rubatoLevel = UTType(exportedAs: "com.zeyanlin.rubato.level")
    static let rubatoBackup = UTType(exportedAs: "com.zeyanlin.rubato.backup")
    static let songs = [.audio, .mpeg4Movie] + ["ogg", "oga", "opus", "webm"].compactMap { UTType(filenameExtension: $0) }
}

struct ExportedFile: FileDocument {
    static let readableContentTypes: [UTType] = [.rubatoLevel, .rubatoBackup]

    enum Source {
        case bytes(Data)
        case file(URL)
    }

    let name: String
    let source: Source

    init(name: String, source: Source) {
        self.name = name
        self.source = source
    }

    init(configuration: ReadConfiguration) throws { throw CocoaError(.featureUnsupported) }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        switch source {
        case .bytes(let data): FileWrapper(regularFileWithContents: data)
        case .file(let url): try FileWrapper(url: url)
        }
    }
}

struct ActivityPresenter: UIViewControllerRepresentable {
    let url: URL?
    let onFinish: () -> Void

    func makeUIViewController(context: Context) -> UIViewController {
        let host = UIViewController()
        host.view.isUserInteractionEnabled = false
        host.view.backgroundColor = .clear
        return host
    }

    func updateUIViewController(_ host: UIViewController, context: Context) {
        guard let url, host.presentedViewController == nil else { return }
        let sheet = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        sheet.completionWithItemsHandler = { _, _, _, _ in onFinish() }
        if let popover = sheet.popoverPresentationController {
            popover.sourceView = host.view
            popover.sourceRect = CGRect(x: host.view.bounds.midX, y: host.view.bounds.midY, width: 0, height: 0)
            popover.permittedArrowDirections = []
        }
        host.present(sheet, animated: true)
    }
}
