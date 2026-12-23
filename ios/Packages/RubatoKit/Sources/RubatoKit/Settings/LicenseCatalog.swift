import Foundation

public struct LicenseItem: Equatable, Identifiable, Sendable {
    public let fileName: String
    public let title: String
    public let source: String

    public var id: String { fileName }
}

/// The licence texts in `licenses/`: line 1 is the name, line 2 the source.
public struct LicenseCatalog: Sendable {
    public static let directory = "licenses"

    private let resources: AppResources

    public init(_ resources: AppResources = .main) { self.resources = resources }

    public func list() -> [LicenseItem] {
        let names = (try? FileManager.default.contentsOfDirectory(atPath: resources.url(Self.directory).path)) ?? []
        return names.filter { $0.hasSuffix(".txt") }.sorted().map { name in
            let lines = read(name)
            let title = Self.shortTitle(lines.first ?? "")
            return LicenseItem(
                fileName: name, title: title.nilIfBlank ?? name, source: lines.dropFirst().first ?? "")
        }
    }

    public func read(_ fileName: String) -> [String] {
        let url = resources.url(Self.directory).appendingPathComponent(fileName)
        guard let text = try? String(contentsOf: url, encoding: .utf8) else { return [] }
        return text.split(separator: "\n", omittingEmptySubsequences: false).map { String($0.trimmingSuffix("\r")) }
    }

    static func shortTitle(_ firstLine: String) -> String {
        var title = firstLine[...]
        for separator in [" (", ", "] {
            if let range = title.range(of: separator) { title = title[..<range.lowerBound] }
        }
        return title.trimmingCharacters(in: .whitespaces)
    }
}

extension Substring {
    fileprivate func trimmingSuffix(_ suffix: String) -> Substring { hasSuffix(suffix) ? dropLast(suffix.count) : self }
}
