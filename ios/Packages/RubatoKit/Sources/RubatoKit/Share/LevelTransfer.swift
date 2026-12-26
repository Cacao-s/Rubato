import Foundation
import Combine
import RubatoCore
import RubatoEditing
import RubatoGenerator

public struct BuiltLevel: Equatable, Sendable {
    public let fileName: String
    public let bytes: Data
}

/// S12 import: the friend's level and what the player chose for it.
@MainActor
public final class ImportDraft: ObservableObject {
    public let level: LevelFile
    /// The song of this device to use.
    @Published public internal(set) var song: SongRef?
    /// Set when the song was filled in because a game with it already exists.
    @Published public internal(set) var sameSongTitle: String?
    @Published public internal(set) var createdId: String?
    @Published public internal(set) var busy = false
    /// How the chosen song compares with the one of the level; nil without a song, or while listening to it.
    @Published public internal(set) var verdict: SongVerdict?
    @Published public internal(set) var listening = false

    init(level: LevelFile) { self.level = level }

    public private(set) lazy var derived = GameDerived.of(
        level.chart, rangeStartMs: level.rangeStartMs, rangeEndMs: level.rangeEndMs)

    public var label: SongLabel {
        SongLabel(
            title: level.song.title, artist: level.song.artist, fileName: level.song.fileName,
            durationMs: level.song.durationMs)
    }

    var state: EditState { EditState(level.chart, level.rangeStartMs, level.rangeEndMs) }

    /// The level for a song in which every moment comes `offset` later.
    func shifted(byMs offset: Int64) -> LevelFile {
        guard offset != 0, let moved = state.shifted(byMs: offset) else { return level }
        var next = level
        next.chart = moved.chart
        next.rangeStartMs = moved.rangeStartMs
        next.rangeEndMs = moved.rangeEndMs
        next.song.print = level.song.print?.shifted(byMs: offset)
        return next
    }
}

public struct LevelTransfer: Sendable {
    let games: GameRepository
    let appVersion: String
    let directory: URL

    public init(games: GameRepository, appVersion: String, directory: URL) {
        self.games = games
        self.appVersion = appVersion
        self.directory = directory
    }

    public func build(_ gameId: String, nowMs: Int64) throws -> BuiltLevel? {
        guard let row = try games.row(gameId) else { return nil }
        let file = LevelFile(
            appVersion: appVersion, exportedAt: nowMs,
            song: LevelSong(
                title: row.songTitle, artist: row.songArtist, fileName: row.songFileName, durationMs: row.songDurationMs,
                print: row.songPrint.flatMap(SongPrint.init(text:))),
            rangeStartMs: row.rangeStartMs, rangeEndMs: row.rangeEndMs, chart: try ChartJson.decode(row.chartJson))
        let label = row.songTitle ?? row.songFileName?.droppingExtension() ?? "rubato"
        return BuiltLevel(
            fileName: LevelFileCodec.defaultFileName(label), bytes: Data(try LevelFileCodec.encode(file).utf8))
    }

    /// Writes the level where the share sheet can read it. Earlier shared files are removed.
    public func writeShared(_ level: BuiltLevel) throws -> URL {
        let folder = directory.appendingPathComponent("shared", isDirectory: true)
        try? FileManager.default.removeItem(at: folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let url = folder.appendingPathComponent(level.fileName)
        try level.bytes.write(to: url, options: .atomic)
        return url
    }

    public func read(_ url: URL) throws -> LevelFile {
        let bytes: Data
        do {
            bytes = try url.readingScoped { url in
                let handle = try FileHandle(forReadingFrom: url)
                defer { try? handle.close() }
                return try handle.read(upToCount: LevelFileCodec.maxBytes + 1) ?? Data()
            }
        } catch {
            throw LevelFileException(.notLevel, "cannot read the file", cause: error)
        }
        return try LevelFileCodec.decode(bytes)
    }

    /// Files opened from another app are copied into `Documents/Inbox` and stay there until deleted.
    func discardInboxCopy(_ url: URL) {
        let folder = url.deletingLastPathComponent()
        guard folder.lastPathComponent == "Inbox", folder.deletingLastPathComponent().lastPathComponent == "Documents"
        else { return }
        try? FileManager.default.removeItem(at: url)
    }
}
