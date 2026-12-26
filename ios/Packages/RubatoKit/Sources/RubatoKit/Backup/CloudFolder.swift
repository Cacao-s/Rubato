import Foundation

public struct CloudFile: Equatable, Sendable {
    public enum Upload: Equatable, Sendable { case done, waiting, full, failed }

    public var url: URL
    public var changedAtMs: Int64
    public var upload: Upload

    public init(url: URL, changedAtMs: Int64, upload: Upload) {
        self.url = url
        self.changedAtMs = changedAtMs
        self.upload = upload
    }
}

/// A folder in the player's own cloud. The system uploads and downloads what is in it.
public protocol CloudFolder: Sendable {
    /// Nil when the player is not signed in or does not let the app use it. Can take seconds: never on the main actor.
    func directory() -> URL?
    /// The backups in it, again after every change, until the reader stops.
    @MainActor func files() -> AsyncStream<[CloudFile]>
}

#if os(iOS)
    /// `Documents` of the app's iCloud container; the Files app shows it as "Rubato".
    struct ICloudFolder: CloudFolder {
        func directory() -> URL? {
            let files = FileManager.default
            guard files.ubiquityIdentityToken != nil, let container = files.url(forUbiquityContainerIdentifier: nil) else { return nil }
            let documents = container.appendingPathComponent("Documents", isDirectory: true)
            try? files.createDirectory(at: documents, withIntermediateDirectories: true)
            return documents
        }

        @MainActor func files() -> AsyncStream<[CloudFile]> {
            AsyncStream { continuation in
                let search = Search { continuation.yield($0) }
                continuation.onTermination = { _ in Task { @MainActor in search.stop() } }
                search.start()
            }
        }

        @MainActor
        private final class Search {
            private let query = NSMetadataQuery()
            private let onFiles: ([CloudFile]) -> Void
            private var observers: [any NSObjectProtocol] = []

            init(onFiles: @escaping ([CloudFile]) -> Void) { self.onFiles = onFiles }

            func start() {
                query.searchScopes = [NSMetadataQueryUbiquitousDocumentsScope]
                query.predicate = NSPredicate(format: "%K LIKE %@", NSMetadataItemFSNameKey, "*.\(BackupModel.fileExtension)")
                observers = [Notification.Name.NSMetadataQueryDidFinishGathering, .NSMetadataQueryDidUpdate].map { name in
                    NotificationCenter.default.addObserver(forName: name, object: query, queue: .main) { [weak self] _ in
                        MainActor.assumeIsolated { self?.report() }
                    }
                }
                query.start()
            }

            func stop() {
                query.stop()
                observers.forEach(NotificationCenter.default.removeObserver)
                observers = []
            }

            private func report() {
                query.disableUpdates()
                defer { query.enableUpdates() }
                onFiles(query.results.compactMap { ($0 as? NSMetadataItem).flatMap(Self.file) })
            }

            private static func file(_ item: NSMetadataItem) -> CloudFile? {
                guard let url = item.value(forAttribute: NSMetadataItemURLKey) as? URL else { return nil }
                let changed = item.value(forAttribute: NSMetadataItemFSContentChangeDateKey) as? Date ?? .distantPast
                return CloudFile(url: url, changedAtMs: Int64(changed.timeIntervalSince1970 * 1000), upload: upload(item))
            }

            private static func upload(_ item: NSMetadataItem) -> CloudFile.Upload {
                if let error = item.value(forAttribute: NSMetadataUbiquitousItemUploadingErrorKey) as? NSError {
                    return error.code == NSUbiquitousFileNotUploadedDueToQuotaError ? .full : .failed
                }
                return item.value(forAttribute: NSMetadataUbiquitousItemIsUploadedKey) as? Bool == false ? .waiting : .done
            }
        }
    }
#endif

#if DEBUG
    /// Stands in for iCloud in tests and, with `-cloudFolder <path>`, in a simulator nobody is signed in to.
    public struct PlainCloudFolder: CloudFolder {
        let url: URL?

        public init(_ url: URL?) { self.url = url }

        public func directory() -> URL? {
            guard let url else { return nil }
            try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
            return url
        }

        public func files() -> AsyncStream<[CloudFile]> {
            AsyncStream { continuation in
                let reading = Task {
                    while !Task.isCancelled {
                        continuation.yield(list())
                        try? await Task.sleep(nanoseconds: 200_000_000)
                    }
                    continuation.finish()
                }
                continuation.onTermination = { _ in reading.cancel() }
            }
        }

        private func list() -> [CloudFile] {
            guard let url, let names = try? FileManager.default.contentsOfDirectory(atPath: url.path) else { return [] }
            return names.map { name in
                let file = url.appendingPathComponent(name)
                let changed = (try? file.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate) ?? .distantPast
                return CloudFile(url: file, changedAtMs: Int64(changed.timeIntervalSince1970 * 1000), upload: .done)
            }
        }
    }
#endif
