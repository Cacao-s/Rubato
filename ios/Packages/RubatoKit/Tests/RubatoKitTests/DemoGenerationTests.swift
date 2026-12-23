import Foundation
import RubatoCore
import Testing

@testable import RubatoKit

/// The real decoder, models and generator on the demo song, against the chart Android made from it.
@Suite(.timeLimit(.minutes(10)))
struct DemoGenerationTests {
    private struct Head: Hashable {
        let t: Int64
        let x: Int
        let kind: NoteKind

        init(_ note: Note) {
            t = note.t
            x = Int((note.x * 1000).rounded())
            kind = note.kind
        }
    }

    private let folder: TemporaryFolder
    private let pipeline: GenerationPipeline
    private let song = SongInfo(
        uri: DemoSongRef.uri, title: DemoSong.title, artist: DemoSong.artist, durationMs: DemoSong.durationMs,
        sourceKind: SongKind.asset)

    init() throws {
        folder = try TemporaryFolder()
        pipeline = GenerationPipeline(
            files: SongFiles(root: folder.url, resources: Repo.assets, library: EmptySongLibrary()),
            decoder: LiveSongDecoder())
    }

    /// Android's MP3 decoder rounds differently (up to 4 of 32768), which moves the end of a few melody notes by a
    /// frame. One hold near the end falls out, and the places after it are chosen again. Fed with Android's samples
    /// the chart is identical.
    @Test func demoSongGivesTheChartAndroidMade() async throws {
        let generated = try await pipeline.run(
            song, startMs: DemoSong.rangeStartMs, endMs: DemoSong.rangeEndMs, onProgress: { _, _ in })
        #expect(generated.modelProblems.isEmpty)

        let mine = generated.song.chart
        let android = try DemoSong.loadChart(Repo.assets)
        func playable(_ chart: Chart) -> [Note] {
            chart.playableNotes(rangeStartMs: DemoSong.rangeStartMs, rangeEndMs: DemoSong.rangeEndMs)
        }
        let theirs = GameDerived.of(android, rangeStartMs: DemoSong.rangeStartMs, rangeEndMs: DemoSong.rangeEndMs)
        let a = playable(mine)
        let b = playable(android)
        let (heads, androidHeads) = (Set(a.map(Head.init)), Set(b.map(Head.init)))
        let (times, androidTimes) = (Set(a.map(\.t)), Set(b.map(\.t)))
        print(
            """
            E2E ios: \(generated.counts) difficulty=\(generated.song.difficulty) maxSimul=\(ChartStats.maxSimultaneous(a)) notes=\(mine.notes.count)
            E2E android: tap=\(theirs.tap) hold=\(theirs.hold) line=\(theirs.line) difficulty=\(theirs.difficulty) maxSimul=\(theirs.maxSimul) notes=\(android.notes.count)
            E2E timing: bpm \(mine.timing.bpm)/\(android.timing.bpm) beats equal \(mine.timing.beats == android.timing.beats) bars equal \(mine.timing.bars == android.timing.bars) sweep equal \(mine.sweep == android.sweep)
            E2E same time, kind, x: \(heads.intersection(androidHeads).count); only ios \(heads.subtracting(androidHeads).count); only android \(androidHeads.subtracting(heads).count)
            E2E same time: \(times.intersection(androidTimes).count); only ios \(times.subtracting(androidTimes).sorted()); only android \(androidTimes.subtracting(times).sorted())
            E2E ms: decode \(generated.decodeMs) analysis \(generated.analysisMs) model \(generated.modelMs) generate \(generated.generateMs)
            """)
        let differing = heads.symmetricDifference(androidHeads)
        for head in differing.sorted(by: { ($0.t, $0.x) < ($1.t, $1.x) }).prefix(60) {
            print("E2E diff \(heads.contains(head) ? "ios    " : "android") \(head.t) \(head.kind) x=\(head.x)")
        }
        #expect(mine.timing == android.timing && mine.sweep == android.sweep)
        #expect(times == androidTimes)
        #expect(differing.allSatisfy { $0.t >= 87_000 })
        #expect(generated.counts.tap == 371 && generated.counts.line == 10)
        #expect((23...24).contains(generated.counts.hold))
        #expect(generated.song.difficulty == 41)
    }

    @Test func progressOnlyGrowsAndCancellingStopsTheModels() async throws {
        let seen = Locked<[(stage: GenerationStage, progress: Float)]>([])
        let running = Locked<Task<Generated, any Error>?>(nil)
        let task = Task { [pipeline, song] in
            try await pipeline.run(song, startMs: 0, endMs: 10_000) { stage, progress in
                seen.withLock { $0.append((stage, progress)) }
                if stage == .melody, progress > 0 { running.withLock { $0 }?.cancel() }
            }
        }
        running.withLock { $0 = task }
        await #expect(throws: CancellationError.self) { try await task.value }
        let reports = seen.withLock { $0 }
        let overall = reports.map { $0.stage.overall($0.progress) }
        #expect(overall == overall.sorted())
        #expect(reports.count { $0.stage == .decode } > 10)
        let last = try #require(reports.last)
        #expect(last.stage == .melody && last.progress < 0.5)
    }
}
