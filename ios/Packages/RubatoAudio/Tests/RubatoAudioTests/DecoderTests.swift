import Foundation
import RubatoCore
import Testing

@testable import RubatoAudio

@Suite(.timeLimit(.minutes(5)))
struct DecoderTests {
    private let decoder = AudioFileDecoder()

    struct Encoded: Sendable, CustomTestStringConvertible {
        var file: String
        var offset: Int64 = 0
        var testDescription: String { file }
    }

    @Test(arguments: [
        Encoded(file: "44100_aac.m4a"), Encoded(file: "48000_aac.m4a"), Encoded(file: "44100_ffmpeg.m4a"),
        Encoded(file: "44100_alac.m4a"), Encoded(file: "44100_adts.aac"), Encoded(file: "44100_lame_cbr.mp3"),
        Encoded(file: "44100_lame_vbr.mp3"), Encoded(file: "48000_lame_vbr.mp3"), Encoded(file: "44100_lame_mono.mp3"),
        Encoded(file: "44100_ffmpeg.mp3"), Encoded(file: "44100_ffmpeg_mono.mp3"),
        Encoded(file: "44100_untagged.mp3", offset: 576),
    ])
    func songTimeZeroIsTheFirstEncodedSample(_ encoded: Encoded) async throws {
        let rate = encoded.file.hasPrefix("48000") ? 48_000 : 44_100
        let pcm = try await decoder.decode(source: Files.fixture(encoded.file), startUs: 0, endUs: 2_000_000)
        #expect(pcm.sampleRate == rate)
        #expect(pcm.startFrame == 0)
        for (window, expected) in [(0..<rate, rate / 2), (rate..<(rate * 2 - 1_000), rate * 3 / 2 + 123)] {
            let found = window.max { abs(Int(pcm.samples[$0 * 2])) < abs(Int(pcm.samples[$1 * 2])) }!
            #expect(abs(Int64(found - expected) - encoded.offset) <= 1, "pulse at \(found), expected \(expected)")
        }
    }

    @Test func wavIsReadBitForBit() async throws {
        let samples = Pulse.samples(sampleRate: 48_000, seconds: 1, at: [0.25, 0.75])
        let url = try temporaryFile("song.wav", wavData(samples, sampleRate: 48_000, channels: 2))
        let pcm = try await decoder.decode(source: .contentUri(url), startUs: 0, endUs: 1_000_000)
        #expect(pcm.samples == samples)
    }

    @Test func monoIsCopiedToBothChannels() async throws {
        let pcm = try await decoder.decode(source: Files.fixture("44100_lame_mono.mp3"), startUs: 0, endUs: 2_000_000)
        #expect(stride(from: 0, to: pcm.samples.count, by: 2).allSatisfy { pcm.samples[$0] == pcm.samples[$0 + 1] })
        #expect(pcm.samples.contains { abs(Int($0)) > 20_000 })
    }

    @Test func demoSongMatchesTheAndroidDecoderSampleForSample() async throws {
        let raw = try Data(contentsOf: Files.fixtures.appendingPathComponent("android_demo_excerpt.raw"))
        let android = raw.withUnsafeBytes { Array($0.bindMemory(to: Int16.self)) }
        let first: Int64 = 2_000_000
        let pcm = try await decoder.decode(source: Files.demoSong, startUs: 45_000_000, endUs: 46_000_000)
        let start = Int(first - pcm.startFrame)
        #expect(start >= 100)
        func error(_ shift: Int) -> Int {
            android.indices.map { abs(Int(pcm.samples[(start + shift + $0) * 2]) - Int(android[$0])) }.max()!
        }
        #expect(error(0) <= 4)
        #expect(error(1) > 500)
        #expect(error(-1) > 500)
    }

    @Test(arguments: ["44100_aac.m4a", "44100_lame_vbr.mp3", "44100_ffmpeg_mono.mp3"])
    func aRangeIsTheSamePieceOfTheWholeSong(_ file: String) async throws {
        let whole = try await decoder.decode(source: Files.fixture(file), startUs: 0, endUs: 2_000_000)
        let part = try await decoder.decode(source: Files.fixture(file), startUs: 400_000, endUs: 1_600_000)
        #expect(part.startFrame == usToFrames(400_000, 44_100))
        #expect(part.endFrame == usToFrames(1_600_000, 44_100))
        #expect(part.samples == Array(whole.samples[(Int(part.startFrame) * 2)..<(Int(part.endFrame) * 2)]))
    }

    @Test func rangePastTheEndStopsAtTheLastSample() async throws {
        let pcm = try await decoder.decode(source: Files.fixture("44100_alac.m4a"), startUs: 1_000_000, endUs: 9_000_000)
        #expect(pcm.endFrame == 88_200)
    }

    @Test func progressClimbsToOne() async throws {
        let seen = Locked([Float]())
        _ = try await decoder.decode(source: Files.demoSong, startUs: 0, endUs: 20_000_000) { value in seen.withLock { $0.append(value) } }
        let values = seen.withLock { $0 }
        #expect(values.count > 20)
        #expect(values == values.sorted())
        #expect(values.last == 1)
    }

    @Test func cancellingStopsTheDecode() async throws {
        let decoder = decoder
        let task = Task { try await decoder.decode(source: Files.demoSong, startUs: 0, endUs: 120_000_000) }
        task.cancel()
        await #expect(throws: CancellationError.self) { try await task.value }
    }

    @Test func manyDecodesAtOnceAllFinish() async throws {
        let decoder = decoder
        let frames = try await withThrowingTaskGroup(of: Int.self) { group in
            for _ in 0..<24 {
                group.addTask { try await decoder.decode(source: Files.fixture("44100_aac.m4a"), startUs: 0, endUs: 2_000_000).frameCount }
            }
            return try await group.reduce(into: []) { $0.append($1) }
        }
        #expect(frames == [Int](repeating: 88_200, count: 24))
    }

    @Test func missingFileIsUnavailable() async {
        await #expect(throws: SongUnavailableException.self) {
            try await decoder.decode(source: .filePath("/no/such/song.mp3"), startUs: 0, endUs: 1)
        }
        await #expect(throws: SongUnavailableException.self) {
            try await decoder.decode(source: .asset("demo/nothing.mp3"), startUs: 0, endUs: 1)
        }
    }

    @Test func unreadableFileIsADecodeError() async throws {
        let url = try temporaryFile("broken.mp3", Data(repeating: 7, count: 5_000))
        await #expect(throws: AudioDecodeException.self) {
            try await decoder.decode(source: .filePath(url.path), startUs: 0, endUs: 1_000_000)
        }
    }

    @Test(arguments: [(0, 60_000, 1_000), (12_345, 51_234, 777), (3_000, 80_000, 200)] as [(Int64, Int64, Int)])
    func waveformGrowsWhileReadingAndEndsLikeTheWholePass(_ fromMs: Int64, _ toMs: Int64, _ buckets: Int) async throws {
        let seen = Locked([[Float]]())
        let request = WaveformRequest(fromMs: fromMs, toMs: toMs, buckets: buckets) { peaks in seen.withLock { $0.append(peaks) } }
        let pcm = try await decoder.decode(source: Files.demoSong, startUs: 4_000_000, endUs: 60_000_000, waveform: request)
        let updates = seen.withLock { $0 }
        #expect(updates.count > 20)
        #expect(updates.last == Waveform.peaks(pcm, fromMs: fromMs, toMs: toMs, buckets: buckets))
        let middle = updates[updates.count / 2]
        #expect(middle.last == 0)
        #expect(middle.contains { $0 > 0.1 })
    }

    @Test func waveformHandlesTheMonoHeaderCorrection() async throws {
        let seen = Locked([Float]())
        let request = WaveformRequest(fromMs: 0, toMs: 2_000, buckets: 40) { peaks in seen.withLock { $0 = peaks } }
        let pcm = try await decoder.decode(source: Files.fixture("44100_ffmpeg_mono.mp3"), startUs: 0, endUs: 2_000_000, waveform: request)
        #expect(seen.withLock { $0 } == Waveform.peaks(pcm, fromMs: 0, toMs: 2_000, buckets: 40))
    }

    @Test(arguments: ["tagged.mp3", "tagged.m4a"])
    func tagsAreRead(_ file: String) async throws {
        let tags = try await SongTags.load(Files.fixture(file))
        #expect(tags.title == "星軌")
        #expect(tags.artist == "Haruta")
        #expect(abs(tags.durationMs - 2_000) < 60)
        #expect(tags.artwork?.prefix(4) == Data([0x89, 0x50, 0x4E, 0x47]))
    }

    @Test func missingTagsAreNil() async throws {
        let tags = try await SongTags.load(Files.fixture("44100_lame_cbr.mp3"))
        #expect(tags.title == nil)
        #expect(tags.artist == nil)
        #expect(tags.artwork == nil)
    }
}
