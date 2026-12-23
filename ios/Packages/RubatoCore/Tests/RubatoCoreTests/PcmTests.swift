import Testing

@testable import RubatoCore

private let sr = 44_100

private func leftOf(_ frame: Int64) -> Int16 { Int16(frame % 30_000) }
private func rightOf(_ frame: Int64) -> Int16 { Int16(-(frame % 30_000)) }

private func stereoOutput(_ frames: Int) -> [Int16] {
    var out = [Int16](repeating: 0, count: frames * 2)
    for f in 0..<frames {
        out[f * 2] = leftOf(Int64(f))
        out[f * 2 + 1] = rightOf(Int64(f))
    }
    return out
}

@discardableResult
private func feed(_ collector: PcmRangeCollector, _ data: [Int16], _ channels: Int, seed: UInt64 = 7) -> Bool {
    var random = SeededRandom(seed)
    var i = 0
    while i < data.count {
        let frames = Int.random(in: 1..<1_500, using: &random)
        let n = min(frames * channels, data.count - i)
        if collector.acceptPcm16(data[i..<(i + n)], channelCount: channels) { return true }
        i += n
    }
    return false
}

private func collector(_ startUs: Int64, _ endUs: Int64, offset: Int64 = 0, rate: Int = sr) -> PcmRangeCollector {
    PcmRangeCollector(sampleRate: rate, startUs: startUs, endUs: endUs, offsetFrames: offset)
}

@Suite struct PcmRangeCollectorTests {
    @Test func keepsOnlyTheRequestedRangeCountingFramesFromFileStart() {
        let c = collector(1_000_000, 1_500_000)
        #expect(c.startFrame == 44_100)
        #expect(c.endFrame == 66_150)

        #expect(feed(c, stereoOutput(3 * sr), 2), "stops once the range end is reached")

        let pcm = c.finish(decoderName: "c2.android.mp3.decoder")
        #expect(pcm.sampleRate == sr)
        #expect(pcm.frameCount == 22_050)
        #expect(pcm.startUs == 1_000_000)
        #expect(pcm.endUs == 1_500_000)
        #expect(pcm.decoderName == "c2.android.mp3.decoder")
        var mismatches = 0
        for f in 0..<pcm.frameCount {
            let source = 44_100 + Int64(f)
            if pcm.samples[f * 2] != leftOf(source) || pcm.samples[f * 2 + 1] != rightOf(source) { mismatches += 1 }
        }
        #expect(mismatches == 0)
    }

    @Test func batchSizesDoNotChangeTheResult() {
        let data = stereoOutput(2 * sr)
        let a = collector(250_000, 1_250_000)
        let b = collector(250_000, 1_250_000)
        feed(a, data, 2, seed: 1)
        feed(b, data, 2, seed: 99)
        #expect(a.finish().samples == b.finish().samples)
    }

    @Test func positiveDecoderOffsetShiftsZeroPointLater() {
        let c = collector(0, 100_000, offset: 1_105)
        feed(c, stereoOutput(sr), 2)
        let pcm = c.finish()
        #expect(pcm.frameCount == 4_410)
        #expect(pcm.samples[0] == leftOf(1_105))
        #expect(pcm.samples[4_409 * 2] == leftOf(1_105 + 4_409))
    }

    @Test func negativeDecoderOffsetPadsSilenceAtStart() {
        let c = collector(0, 10_000, offset: -100)
        feed(c, stereoOutput(sr), 2)
        let pcm = c.finish()
        #expect(pcm.frameCount == 441)
        #expect(pcm.samples[0..<200].allSatisfy { $0 == 0 })
        #expect(pcm.samples[100 * 2] == leftOf(0))
        #expect(pcm.samples[440 * 2] == leftOf(340))
    }

    @Test func monoIsCopiedToBothChannels() {
        let mono = (0..<sr).map { Int16($0 % 1_000) }
        let c = collector(500_000, 600_000)
        feed(c, mono, 1)
        let pcm = c.finish()
        #expect(pcm.frameCount == 4_410)
        var mismatches = 0
        for f in 0..<pcm.frameCount {
            let expected = Int16((22_050 + f) % 1_000)
            if pcm.samples[f * 2] != expected || pcm.samples[f * 2 + 1] != expected { mismatches += 1 }
        }
        #expect(mismatches == 0)
    }

    @Test func floatOutputIsConvertedTo16Bit() {
        let c = collector(0, 1_000, rate: 48_000)
        let data = (0..<96).map { Float($0 % 2 == 0 ? 0.5 : -2) }
        #expect(c.acceptFloat(data, channelCount: 2))
        let pcm = c.finish()
        #expect(pcm.frameCount == 48)
        #expect(pcm.samples[0] == 16_384)
        #expect(pcm.samples[1] == -32_767)
    }

    @Test func songShorterThanRangeKeepsWhatWasDecoded() {
        let c = collector(500_000, 5_000_000)
        #expect(!feed(c, stereoOutput(sr), 2))
        #expect(!c.isComplete)
        let pcm = c.finish()
        #expect(pcm.frameCount == sr - 22_050)
        #expect(pcm.samples[0] == leftOf(22_050))
    }

    @Test func progressFollowsDecoderPositionUpToRangeEnd() {
        let c = collector(1_000_000, 2_000_000)
        #expect(c.progress == 0)
        c.acceptPcm16(stereoOutput(sr), channelCount: 2)
        #expect(close(c.progress, 0.5, 0.001))
        c.acceptPcm16(stereoOutput(sr), channelCount: 2)
        #expect(c.progress == 1)
        #expect(c.isComplete)
    }

    @Test func usAndFramesRoundTripAtCommonRates() {
        #expect(usToFrames(1_000_000, 44_100) == 44_100)
        #expect(framesToUs(44_100, 44_100) == 1_000_000)
        #expect(framesToUs(1, 44_100) == 22)
        #expect(usToFrames(-1, 44_100) == -1)
        #expect(usToFrames(-1_000_000, 48_000) == -48_000)
        #expect(framesToUs(-1, 48_000) == -21)
    }
}

@Suite struct PcmReaderTests {
    private let pcm = DecodedPcm(
        sampleRate: 1_000, startFrame: 100, samples: [100, -100, 101, -101, 102, -102, 103, -103, 104, -104])

    private func read(_ first: Int64, _ frames: Int) -> [Int16] {
        var out = [Int16](repeating: 9, count: frames * 2)
        PcmReader(pcm).read(firstSongFrame: first, frames: frames, out: &out)
        return out
    }

    @Test func readsInsideTheRange() {
        #expect(read(101, 2) == [101, -101, 102, -102])
    }

    @Test func padsSilenceBeforeStartAndAfterEnd() {
        #expect(read(98, 4) == [0, 0, 0, 0, 100, -100, 101, -101])
        #expect(read(103, 3) == [103, -103, 104, -104, 0, 0])
        #expect(read(99, 7) == [0, 0, 100, -100, 101, -101, 102, -102, 103, -103, 104, -104, 0, 0])
    }

    @Test func fullySilentOutsideTheRange() {
        #expect(read(-2_000, 3) == [0, 0, 0, 0, 0, 0])
        #expect(read(105, 3) == [0, 0, 0, 0, 0, 0])
    }

    @Test func repeatedReadsDoNotDisturbEachOther() {
        let reader = PcmReader(pcm)
        var a: [Int16] = [0, 0]
        var b: [Int16] = [0, 0]
        reader.read(firstSongFrame: 104, frames: 1, out: &a)
        reader.read(firstSongFrame: 100, frames: 1, out: &b)
        #expect(a == [104, -104])
        #expect(b == [100, -100])
        #expect(Array(pcm.samples[0..<2]) == [100, -100])
    }
}

@Suite struct SpeedMapTests {
    private let rate = 44_100

    @Test func emptyMapIsAStraightLineFromTheStartAtThePlaybackSpeed() {
        let map = SpeedMap(startSourceFrame: 44_100 * 10, speed: 0.5, sampleRate: rate)
        #expect(map.sourceUsAt(0) == 10_000_000)
        #expect(map.sourceUsAt(1_000_000) == 10_500_000)
        #expect(map.sourceUsAt(2_000_000) == 11_000_000)
    }

    @Test func entriesAreInterpolatedAndTheSourcePositionCanLagBehindTheLine() {
        let map = SpeedMap(startSourceFrame: 0, speed: 0.5, sampleRate: rate)
        map.record(outputFrame: 8_820, sourceFrame: 3_000)
        map.record(outputFrame: 17_640, sourceFrame: 7_000)
        #expect(close(map.sourceFrameAt(8_820), 3_000, 1e-9))
        #expect(close(map.sourceFrameAt(13_230), 5_000, 1e-9))
        #expect(close(map.sourceFrameAt(4_410), 1_500, 1e-9))
        #expect(close(map.sourceFrameAt(18_640), 7_000 + 1_000 * 0.5, 1e-9))
    }

    @Test func sourceTimeFollowsTheTableWhenTheOutputClockReportsOutputTime() {
        let map = SpeedMap(startSourceFrame: 441_000, speed: 0.75, sampleRate: rate)
        for i in 1...10 { map.record(outputFrame: Int64(i) * 4_410, sourceFrame: Double(i) * 3_307.5) }
        #expect(map.sourceUsAt(1_000_000) == 10_000_000 + 750_000)
        #expect(map.sourceUsAt(500_000) == 10_000_000 + 375_000)
    }

    @Test func nonIncreasingOutputFramesAreIgnored() {
        let map = SpeedMap(startSourceFrame: 0, speed: 0.5, sampleRate: rate)
        map.record(outputFrame: 1_000, sourceFrame: 500)
        map.record(outputFrame: 1_000, sourceFrame: 999)
        map.record(outputFrame: 900, sourceFrame: 999)
        #expect(close(map.sourceFrameAt(1_000), 500, 1e-9))
    }

    @Test func manyEntriesGrowTheTableAndKeepTheLookupRight() {
        let map = SpeedMap(startSourceFrame: 0, speed: 0.5, sampleRate: rate)
        for i in 1...5_000 { map.record(outputFrame: Int64(i) * 100, sourceFrame: Double(i) * 50) }
        #expect(close(map.sourceFrameAt(250_000), 125_000, 1e-9))
        #expect(close(map.sourceFrameAt(25_100), 12_550, 1e-9))
    }

    @Test func negativeOutputTimeBeforeTheSegmentIsStillOnTheLine() {
        let map = SpeedMap(startSourceFrame: 44_100, speed: 0.5, sampleRate: rate)
        #expect(map.sourceUsAt(-500_000) == 1_000_000 - 250_000)
    }
}

@Suite struct WaveformTests {
    private func pcm(_ seconds: Int, rate: Int = 1000, loudFromSecond: Int = Int.max) -> DecodedPcm {
        var samples = [Int16](repeating: 0, count: seconds * rate * 2)
        for f in 0..<(seconds * rate) where f / rate >= loudFromSecond {
            samples[f * 2] = 16_384
            samples[f * 2 + 1] = 16_384
        }
        return DecodedPcm(sampleRate: rate, startFrame: 0, samples: samples)
    }

    @Test func quietPartIsZeroAndLoudPartIsHalfScale() {
        let peaks = Waveform.peaks(pcm(4, loudFromSecond: 2), fromMs: 0, toMs: 4_000, buckets: 4)
        #expect(close(peaks[0], 0, 1e-6))
        #expect(close(peaks[1], 0, 1e-6))
        #expect(close(peaks[2], 0.5, 1e-6))
        #expect(close(peaks[3], 0.5, 1e-6))
    }

    @Test func rangeOutsideTheDecodedAudioIsSilent() {
        let peaks = Waveform.peaks(pcm(2, loudFromSecond: 0), fromMs: 1_000, toMs: 5_000, buckets: 4)
        #expect(close(peaks[0], 0.5, 1e-6))
        #expect(close(peaks[2], 0, 1e-6))
        #expect(close(peaks[3], 0, 1e-6))
    }

    @Test func emptyRangeGivesAllZeros() {
        #expect(Waveform.peaks(pcm(2), fromMs: 500, toMs: 500, buckets: 3)[1] == 0)
    }
}
