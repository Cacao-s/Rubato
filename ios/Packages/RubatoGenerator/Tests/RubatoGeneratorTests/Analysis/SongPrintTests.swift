import Foundation
import RubatoCore
import Testing

@testable import RubatoGenerator

@Suite struct SongPrintTests {
    private static let rate = AnalysisAudio.sampleRate

    /// A tune without a steady beat, so no two places of it look alike.
    private static func tune(seconds: Double, seed: Int) -> [Float] {
        let random = KotlinRandom(seed)
        var out = Synth.whiteNoise(Int(seconds * Double(rate)), 0.003, seed: seed)
        var at = 0.0
        while at < seconds {
            let pitch = 110 * pow(2, Double(random.nextInt(36)) / 12)
            Synth.addToneBurst(&out, pitch, at, 0.08 + random.nextDouble() * 0.3, amp: 0.1 + random.nextDouble() * 0.4)
            at += 0.09 + random.nextDouble() * 0.35
        }
        return out
    }

    private func print(_ audio: [Float], _ from: Double, _ to: Double) throws -> SongPrint {
        let slice = Array(audio[Int(from * Double(Self.rate))..<min(Int(to * Double(Self.rate)), audio.count)])
        return try #require(SongPrint.of(slice, startMs: Int64(from * 1000)))
    }

    /// `song` heard in a file whose beginning is `ms` later (or earlier when negative), quieter and noisier.
    private func copy(_ song: [Float], laterBy ms: Double) -> [Float] {
        let frames = Int((abs(ms) / 1000 * Double(Self.rate)).rounded())
        let moved = ms >= 0 ? [Float](repeating: 0, count: frames) + song : Array(song.dropFirst(frames))
        let noise = Synth.whiteNoise(moved.count, 0.004, seed: 99)
        return zip(moved, noise).map { $0 * 0.4 + $1 }
    }

    @Test(arguments: [0.0, 26.0, 523.0, -3_217.0, 14_900.0, -9_004.0])
    func findsHowFarTheOtherFileIsOff(_ laterBy: Double) throws {
        let song = Self.tune(seconds: 100, seed: 5)
        let mine = try print(song, 20, 80)
        let other = copy(song, laterBy: laterBy)
        let span = try #require(mine.searchSpan(durationMs: Int64(other.count * 1000 / Self.rate)))
        let match = try #require(mine.match(try print(other, Double(span.startMs) / 1000, Double(span.endMs) / 1000)))
        #expect(match.likeness > 0.85)
        #expect(abs(Double(match.offsetMs) - laterBy) <= 3)
    }

    @Test func anotherSongIsNotAlike() throws {
        let mine = try print(Self.tune(seconds: 60, seed: 5), 0, 60)
        for seed in 6...9 {
            let other = try print(Self.tune(seconds: 60, seed: seed), 0, 60)
            #expect(try #require(mine.match(other)).likeness < 0.4)
        }
    }

    /// The end of a looped song is as good a match as its middle; the place that overlaps most wins.
    @Test func aLoopIsMatchedWhereMostOfItOverlaps() throws {
        let bar = Self.tune(seconds: 4, seed: 3)
        let song = Array([[Float]](repeating: bar, count: 6).joined())
        let mine = try print(song, 0, 24)
        let match = try #require(mine.match(try print(copy(song, laterBy: 700), 0, 24.7)))
        #expect(abs(match.offsetMs - 700) <= 3)
    }

    @Test func silenceAndShortSoundsHaveNoPrint() {
        #expect(SongPrint.of(Synth.silence(20), startMs: 0) == nil)
        #expect(SongPrint.of(Synth.sine(440, 2, Self.rate), startMs: 0) == nil)
    }

    @Test func nothingToCompareWhenTheFileEndsBeforeThePrint() {
        let print = SongPrint(startMs: 100_000, levels: [UInt8](repeating: 1, count: 1_000))
        #expect(print.searchSpan(durationMs: 60_000) == nil)
        #expect(print.searchSpan(durationMs: 95_000) == TimeSpan(85_000, 95_000))
        #expect(print.match(SongPrint(startMs: 0, levels: [UInt8](repeating: 1, count: 1_000))) == nil)
    }

    @Test func theMiddleMinuteOfTheRangeIsUsed() {
        #expect(SongPrint.span(startMs: 30_000, endMs: 120_000) == TimeSpan(45_000, 105_000))
        #expect(SongPrint.span(startMs: 30_000, endMs: 41_000) == TimeSpan(30_000, 41_000))
    }

    @Test func textRoundTrips() throws {
        let print = SongPrint(startMs: -120, levels: (0..<6_000).map { UInt8($0 % 256) })
        #expect(print.text.utf8.count <= SongPrint.maxTextLength)
        #expect(SongPrint(text: print.text) == print)
    }

    @Test(arguments: ["", "v1", "v2;0;AAAA", "v1;x;AAAA", "v1;0;AAAA", "v1;0;***", "v1;9999999999999;AAAA", "v1;0;AAAA;1"])
    func brokenTextIsRefused(_ text: String) { #expect(SongPrint(text: text) == nil) }

    @Test func tooLongTextIsRefused() {
        #expect(SongPrint(text: "v1;0;" + String(repeating: "A", count: SongPrint.maxTextLength)) == nil)
    }
}
