import Foundation
import RubatoCore
import Testing

@testable import RubatoKit

struct NoticeDurationTests {
    private let restoredZh = "還原完成：30 個遊戲。找不到音樂的遊戲，點進去重新指定歌；延遲校正和觸控測試不在備份裡，換了手機要重做"
    private let restoredEn =
        "Restore finished: 30 games. For games with no music, open them and pick the song again. "
        + "Latency calibration and the touch test aren’t in a backup, so redo them on a new phone."

    @Test func shortNoticeStaysTheMinimum() {
        #expect(NoticeDuration.millis("音樂換好了") == NoticeDuration.minMs)
        #expect(NoticeDuration.millis("Music updated") == NoticeDuration.minMs)
    }

    @Test func restoreNoticeStaysLongerInBothLanguages() {
        for text in [restoredZh, restoredEn] {
            #expect((7_000...NoticeDuration.maxMs).contains(NoticeDuration.millis(text)))
        }
    }

    @Test func chineseCharactersCountMoreThanLetters() {
        #expect(
            NoticeDuration.millis(String(repeating: "字", count: 30))
                > NoticeDuration.millis(String(repeating: "a", count: 30)))
    }

    @Test func neverLongerThanTheMaximum() {
        #expect(NoticeDuration.millis(String(repeating: "字", count: 500)) == NoticeDuration.maxMs)
    }
}

struct SongListingTests {
    private static func song(_ id: Int, _ title: String?, _ artist: String? = nil, _ file: String? = nil) -> DeviceSong {
        DeviceSong(
            uri: "ipod-library:\(id)", title: title, artist: artist, durationMs: 200_000,
            fileName: file ?? "f\(id).mp3")
    }

    private let songs = [
        song(1, "Alpha", "Zed"), song(2, "Beta", "Yan"), song(3, "Gamma Live", "Zed"), song(4, nil, nil, "Delta.mp3"),
    ]

    private func rows(_ query: String = "", created: Set<String> = [], hint: SongLabel? = nil) -> [SongListing.Row] {
        SongListing.rows(songs, query: query, createdUris: created, hint: hint)
    }

    private func ids(_ rows: [SongListing.Row]) -> [String] { rows.map { String($0.song.uri.dropFirst(13)) } }

    @Test func searchMatchesTitleOrArtistIgnoringCase() {
        #expect(ids(rows("zed")) == ["1", "3"])
        #expect(ids(rows(" BETA ")) == ["2"])
        #expect(rows("nothing").isEmpty)
    }

    @Test func songWithoutTagShowsFileNameWithoutExtension() {
        #expect(songs[3].displayTitle == "Delta")
        #expect(rows("delta").count == 1)
    }

    @Test func createdMarksSongsWhoseUriIsAlreadyAGame() {
        #expect(rows(created: ["ipod-library:2"]).map(\.created) == [false, true, false, false])
    }

    @Test func hintPutsTheSameNamedSongFirstAndMarksIt() {
        let rows = rows(hint: SongLabel(title: " beta ", artist: nil, fileName: nil, durationMs: 200_000))
        #expect(ids(rows) == ["2", "1", "3", "4"])
        #expect(rows[0].maybe)
        #expect(!rows[1].maybe)
    }

    @Test func hintFallsBackToFileNameWhenTitleIsMissing() {
        let rows = rows(hint: SongLabel(title: nil, artist: nil, fileName: "Delta.mp3", durationMs: 200_000))
        #expect(ids(rows).first == "4")
        #expect(rows[0].maybe)
    }

    @Test func withoutHintOrderIsKept() {
        #expect(ids(rows()) == ["1", "2", "3", "4"])
    }
}

struct SongFilesTests {
    private let folder: TemporaryFolder
    private let library = FakeLibrary()
    private let files: SongFiles

    init() throws {
        folder = try TemporaryFolder()
        files = SongFiles(root: folder.url.appendingPathComponent("app"), resources: Repo.assets, library: library)
    }

    private var stored: [String] {
        ((try? FileManager.default.contentsOfDirectory(atPath: folder.url.path + "/app/Songs")) ?? []).sorted()
    }

    @Test func locationsSurviveTheRoundTripThroughTheDatabase() {
        let all: [(String, SongLocation)] = [
            ("asset:demo/demo-song.mp3", .asset(path: "demo/demo-song.mp3")), ("songs/a.m4a", .file(name: "a.m4a")),
            ("ipod-library:18446744073709551615", .library(persistentId: .max)),
            ("content://media/external/audio/media/42", .unknown("content://media/external/audio/media/42")),
        ]
        for (uri, location) in all {
            #expect(SongSources.decode(uri) == location)
            #expect(SongSources.encode(location) == uri)
        }
    }

    @Test func aStoredNameNeverLeavesTheSongsFolder() {
        #expect(SongSources.decode("songs/../rubato.db") == .unknown("songs/../rubato.db"))
        #expect(SongSources.decode("songs/..") == .unknown("songs/.."), "a backup must not make us delete the folder")
        #expect(files.url("songs/../rubato.db") == nil)
    }

    @Test func pickedFileIsCopiedOnceAndReadable() throws {
        let picked = try folder.file("My Song.MP3", "one")
        let uri = try files.importFile(picked)
        #expect(uri.hasPrefix("songs/") && uri.hasSuffix(".mp3"))
        #expect(files.isReadable(uri))
        #expect(try files.importFile(picked) == uri)
        #expect(try files.importFile(folder.file("Other.mp3", "two")) != uri)
        #expect(stored.count == 2)
    }

    @Test(arguments: ["mp3", "m4a", "aac", "mp4", "wav", "flac", "ogg", "opus", "webm"])
    func everySupportedKindIsCopied(_ ext: String) throws {
        #expect(try files.importFile(folder.file("song.\(ext)", ext)).hasSuffix(".\(ext)"))
    }

    @Test func otherKindsOfFilesAreRefused() throws {
        let picked = try folder.file("notes.txt", "x")
        #expect(throws: UnsupportedSongException.self) { try files.importFile(picked) }
        #expect(throws: SongUnavailableException.self) {
            try files.importFile(folder.url.appendingPathComponent("gone.mp3"))
        }
    }

    @Test func unusedCopiesFromEarlierRunsAreRemoved() throws {
        let kept = try files.importFile(folder.file("a.mp3", "a"))
        _ = try files.importFile(folder.file("b.mp3", "b"))
        files.removeUnused(keep: [])
        #expect(stored.count == 2, "songs copied in this run may still be on S3")
        let nextRun = SongFiles(root: folder.url.appendingPathComponent("app"), resources: Repo.assets, library: library)
        nextRun.removeUnused(keep: [kept])
        #expect(stored.map { "songs/\($0)" } == [kept])
        nextRun.release(kept)
        #expect(!nextRun.isReadable(kept))
    }

    @Test func androidSongsHaveNoMusicHere() {
        #expect(!files.isReadable("content://media/external/audio/media/42"))
        #expect(!files.isReadable(nil))
        #expect(files.isReadable(DemoSongRef.uri))
    }
}

struct DemoSongTests {
    @Test func bundledChartIsValidForTheDefaultRange() throws {
        let chart = try DemoSong.loadChart(Repo.assets)
        #expect(
            ChartValidator.rangeProblems(chart, rangeStartMs: DemoSong.rangeStartMs, rangeEndMs: DemoSong.rangeEndMs)
                == [])
        let notes = chart.playableNotes(rangeStartMs: DemoSong.rangeStartMs, rangeEndMs: DemoSong.rangeEndMs)
        #expect(!notes.isEmpty)
        #expect(ChartStats.maxSimultaneous(notes) <= ChartStats.maxSimultaneousAuto)
    }

    @Test func defaultRangeIsTheFirstNinetySecondsOrTheWholeSong() {
        #expect(DemoSong.rangeStartMs == 0)
        #expect(DemoSong.rangeEndMs == min(90_000, DemoSong.durationMs))
    }

    @Test func songAndLicenseAreBundled() throws {
        #expect(FileManager.default.fileExists(atPath: Repo.assets.url(DemoSong.songAsset).path))
        #expect(LicenseCatalog(Repo.shared).read("demo-song.txt").joined().contains("CC0"))
    }
}

struct RangeScaleTests {
    private let scale = RangeScale(totalWidth: 1000, inset: 50)

    @Test func theTimelineStartsAndEndsInsideTheSideMargins() {
        #expect(abs(scale.x(of: 0, maxMs: 200_000) - 50) < 0.01)
        #expect(abs(scale.x(of: 200_000, maxMs: 200_000) - 950) < 0.01)
        #expect(abs(scale.x(of: 100_000, maxMs: 200_000) - 500) < 0.01)
    }

    @Test func aFingerInTheMarginsCountsAsTheStartOrTheEnd() {
        #expect(scale.ms(at: 0, maxMs: 200_000) == 0)
        #expect(scale.ms(at: 49, maxMs: 200_000) == 0)
        #expect(scale.ms(at: 1000, maxMs: 200_000) == 200_000)
        #expect(scale.ms(at: 960, maxMs: 200_000) == 200_000)
    }

    @Test func aFingerOnTheTimelineSnapsToWholeSeconds() {
        #expect(scale.ms(at: 500, maxMs: 200_000) == 100_000)
        #expect(scale.ms(at: 54.6, maxMs: 200_000) == 1_000)
        #expect(scale.ms(at: scale.x(of: 37_000, maxMs: 200_000), maxMs: 200_000) == 37_000)
    }

    @Test func aNarrowControlKeepsAUsableTimeline() {
        let narrow = RangeScale(totalWidth: 60, inset: 50)
        #expect(abs(narrow.left - 30) < 0.01)
        #expect(abs(narrow.width - 1) < 0.01)
    }
}
