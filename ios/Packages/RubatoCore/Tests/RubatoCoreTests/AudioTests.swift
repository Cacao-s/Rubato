import Dispatch
import Testing

@testable import RubatoCore

private let ms: Int64 = 1_000_000
private let sec: Int64 = 1_000_000_000
private let wrap: Int64 = 1 << 32

@Suite struct BufferSizeTunerTests {
    @Test func musicGrowsOnUnderrunOnly() {
        let tuner = BufferSizeTuner(
            initialFrames: 4_410, minFrames: 4_410, maxFrames: 17_640, stepFrames: 2_205, allowDecrease: false)
        #expect(tuner.onCheck(0) == nil)
        for _ in 0..<20 { #expect(tuner.onCheck(0) == nil) }
        #expect(tuner.onCheck(1) == 6_615)
        #expect(tuner.onCheck(1) == nil)
        #expect(tuner.onCheck(3) == 8_820)
        #expect(tuner.onCheck(4) == 11_025)
        #expect(tuner.onCheck(5) == 13_230)
        #expect(tuner.onCheck(6) == 15_435)
        #expect(tuner.onCheck(7) == 17_640)
        #expect(tuner.onCheck(8) == nil, "capped at max")
        #expect(tuner.sizeFrames == 17_640)
    }

    @Test func lowLatencyShrinksUntilUnderrunThenSettles() {
        let tuner = BufferSizeTuner(
            initialFrames: 960, minFrames: 480, maxFrames: 1_920, stepFrames: 240, allowDecrease: true,
            quietChecksBeforeDecrease: 3)
        #expect(tuner.onCheck(2) == nil)
        #expect(tuner.onCheck(2) == nil)
        #expect(tuner.onCheck(2) == nil)
        #expect(tuner.onCheck(2) == 720)
        for _ in 0..<2 { #expect(tuner.onCheck(2) == nil) }
        #expect(tuner.onCheck(2) == 480)
        for _ in 0..<10 { #expect(tuner.onCheck(2) == nil, "stays at min") }
        #expect(tuner.onCheck(3) == 720)
        for _ in 0..<10 { #expect(tuner.onCheck(3) == nil, "settled after an underrun") }
        #expect(tuner.sizeFrames == 720)
    }

    @Test func initialSizeIsClampedToBounds() {
        func size(_ initial: Int) -> Int {
            BufferSizeTuner(initialFrames: initial, minFrames: 100, maxFrames: 200, stepFrames: 10, allowDecrease: false)
                .sizeFrames
        }
        #expect(size(10) == 100)
        #expect(size(500) == 200)
    }
}

@Suite struct ClockSnapshotTests {
    @Test func frozenAlwaysReturnsSameTime() {
        let clock = ClockSnapshot.frozen(1_234_567)
        #expect(!clock.running)
        #expect(clock.songTimeAt(0) == 1_234_567)
        #expect(clock.songTimeAt(99 * sec) == 1_234_567)
    }

    @Test func runningFollowsSystemClock() {
        let clock = ClockSnapshot.running(10 * sec, -2_000_000)
        #expect(clock.running)
        #expect(clock.songTimeAt(10 * sec) == -2_000_000)
        #expect(clock.songTimeAt(11 * sec) == -1_000_000)
        #expect(clock.songTimeAt(12 * sec + 500_000) == 500)
        #expect(clock.songTimeAt(10 * sec - 5 * ms) == -2_005_000)
    }

    @Test func correctionShrinksAtSlewRateThenStops() {
        let corrected = ClockSnapshot.running(0, 0).withCorrection(15_000, startNanos: sec, slewUsPerSecond: 10_000)
        #expect(corrected.correctionAt(0) == 15_000)
        #expect(corrected.correctionAt(sec) == 15_000)
        #expect(corrected.correctionAt(sec + 500 * ms) == 10_000)
        #expect(corrected.correctionAt(2 * sec) == 5_000)
        #expect(corrected.correctionAt(2 * sec + 500 * ms) == 0)
        #expect(corrected.correctionAt(60 * sec) == 0)
        #expect(corrected.songTimeAt(2 * sec) == 2_000_000 + 5_000)
    }

    @Test func negativeCorrectionShrinksTowardZeroToo() {
        let corrected = ClockSnapshot.running(0, 0).withCorrection(-8_000, startNanos: 0, slewUsPerSecond: 10_000)
        #expect(corrected.correctionAt(0) == -8_000)
        #expect(corrected.correctionAt(500 * ms) == -3_000)
        #expect(corrected.correctionAt(800 * ms) == 0)
        #expect(corrected.correctionAt(sec) == 0)
    }
}

@Suite struct DecoderOffsetTests {
    private func referencePcm(_ frames: Int, pulseAt: Int, noise: Int = 30) -> [Int16] {
        var random = SeededRandom(3)
        let kernel = [-2_000, 4_000, 12_000, 24_000, 12_000, 4_000, -2_000]
        var data = [Int16](repeating: 0, count: frames * 2)
        for f in 0..<frames {
            var v = Int.random(in: -noise...noise, using: &random)
            let k = f - pulseAt + kernel.count / 2
            if kernel.indices.contains(k) { v += kernel[k] }
            data[f * 2] = Int16(v)
            data[f * 2 + 1] = Int16(v)
        }
        return data
    }

    @Test func findsSmearedPulse() {
        #expect(PulseLocator.locate(referencePcm(44_100, pulseAt: 10_000), channelCount: 2) == 10_000)
        #expect(PulseLocator.locate(referencePcm(44_100, pulseAt: 11_105), channelCount: 2) == 11_105)
    }

    @Test func offsetIsFoundMinusExpected() throws {
        let found = try #require(PulseLocator.locate(referencePcm(44_100, pulseAt: 10_529), channelCount: 2))
        #expect(PulseLocator.offsetFrames(foundFrame: found, expectedFrame: 10_000) == 529)
        #expect(PulseLocator.offsetFrames(foundFrame: 9_988, expectedFrame: 10_000) == -12)
    }

    @Test func silenceOrNoiseIsInconclusive() {
        #expect(PulseLocator.locate([Int16](repeating: 0, count: 2_000), channelCount: 2) == nil)
        var random = SeededRandom(5)
        let noise = (0..<20_000).map { _ in Int16.random(in: -20_000..<20_000, using: &random) }
        #expect(PulseLocator.locate(noise, channelCount: 2) == nil)
        #expect(PulseLocator.locate([Int16](), channelCount: 2) == nil)
    }

    @Test func remeasureWhenSystemOrDecoderChanges() {
        let stored = DecoderOffset(
            decoderName: "c2.android.mp3.decoder", sdk: 35, fingerprint: "a/b:15", offsetFrames: 0, measuredAt: 1)
        #expect(stored.isValidFor(decoderName: "c2.android.mp3.decoder", sdk: 35, fingerprint: "a/b:15"))
        #expect(!stored.isValidFor(decoderName: "c2.android.mp3.decoder", sdk: 36, fingerprint: "a/b:15"))
        #expect(!stored.isValidFor(decoderName: "c2.android.mp3.decoder", sdk: 35, fingerprint: "a/b:16"))
        #expect(!stored.isValidFor(decoderName: "OMX.google.mp3.decoder", sdk: 35, fingerprint: "a/b:15"))
    }
}

@Suite struct FrameUnwrapperTests {
    @Test func passesThroughBeforeWrap() {
        let u = FrameUnwrapper()
        #expect(u.unwrap(0) == 0)
        #expect(u.unwrap(1_000) == 1_000)
        #expect(u.unwrap(44_100) == 44_100)
    }

    @Test func keepsCountingAfterWrap() {
        let u = FrameUnwrapper(start: wrap - 100)
        #expect(u.unwrap(wrap - 50) == wrap - 50)
        #expect(u.unwrap(30) == wrap + 30)
        #expect(u.unwrap(5_000) == wrap + 5_000)
        #expect(u.unwrap(1 << 31) == wrap + (1 << 31))
        #expect(u.unwrap(wrap - 10) == 2 * wrap - 10)
        #expect(u.unwrap(7) == 2 * wrap + 7)
    }

    @Test func acceptsSignedIntHeadPosition() {
        let u = FrameUnwrapper(start: Int64(Int32.max) - 10)
        #expect(u.unwrap(Int64(Int32.min)) == Int64(Int32.max) + 1)
        #expect(u.unwrap(-1) == wrap - 1)
        #expect(u.unwrap(3) == wrap + 3)
    }

    @Test func smallBackwardJitterIsNotAWrap() {
        let u = FrameUnwrapper()
        #expect(u.unwrap(10_000) == 10_000)
        #expect(u.unwrap(9_990) == 9_990)
        #expect(u.unwrap(10_020) == 10_020)
    }

    @Test func smallBackwardJitterRightAfterWrapGoesBackAcrossIt() {
        let u = FrameUnwrapper(start: wrap - 5)
        #expect(u.unwrap(3) == wrap + 3)
        #expect(u.unwrap(wrap - 2) == wrap - 2)
        #expect(u.unwrap(8) == wrap + 8)
    }
}

@Suite struct GainEnvelopeTests {
    private let envelope = GainEnvelope.fadeInOut(
        inStartUs: 0, inEndUs: 1_000_000, outStartUs: 10_000_000, outEndUs: 11_000_000)

    @Test func interpolatesBetweenPointsAndHoldsEnds() {
        #expect(envelope.gainAt(-5_000_000) == 0)
        #expect(envelope.gainAt(0) == 0)
        #expect(close(envelope.gainAt(250_000), 0.25, 1e-6))
        #expect(envelope.gainAt(1_000_000) == 1)
        #expect(envelope.gainAt(5_000_000) == 1)
        #expect(close(envelope.gainAt(10_500_000), 0.5, 1e-6))
        #expect(envelope.gainAt(20_000_000) == 0)
        #expect(GainEnvelope.none.gainAt(123) == 1)
    }

    @Test func appliesPerFrameToBothChannels() {
        var samples = [Int16](repeating: 10_000, count: 20)
        envelope.apply(&samples, frames: 10, firstSongFrame: 500, sampleRate: 1_000)
        for f in 0..<10 {
            let expected = Int16(10_000 * Double(500 + f) / 1_000.0)
            #expect(samples[f * 2] == expected)
            #expect(samples[f * 2 + 1] == expected)
        }
    }

    @Test func leavesUnitySectionUntouched() {
        var samples = (0..<200).map { Int16(truncatingIfNeeded: $0 * 37) }
        let copy = samples
        envelope.apply(&samples, frames: 100, firstSongFrame: 2_000, sampleRate: 1_000)
        #expect(samples == copy)
    }
}

@Suite struct HitMixerTests {
    private func constant(_ value: Float, _ frames: Int) -> HitSound {
        HitSound(samples: Array(repeating: value, count: frames * 2), sampleRate: 48_000)
    }

    private func zeros(_ count: Int) -> [Int16] { Array(repeating: 0, count: count) }

    @Test func silenceWhenNothingTriggered() {
        let mixer = HitMixer()
        var out = [Int16](repeating: 123, count: 64)
        mixer.mix(&out, frames: 32)
        #expect(out.allSatisfy { $0 == 0 })
    }

    @Test func triggeredSoundStartsAtNextBatchAndEnds() {
        let mixer = HitMixer()
        mixer.trigger(constant(0.5, 10))
        var out = zeros(16)
        mixer.mix(&out, frames: 8)
        #expect(out.allSatisfy { $0 == floatToPcm16(0.5) })
        #expect(mixer.activeVoices == 1)
        mixer.mix(&out, frames: 8)
        for f in 0..<2 { #expect(out[f * 2] == floatToPcm16(0.5)) }
        for f in 2..<8 { #expect(out[f * 2] == 0) }
        #expect(mixer.activeVoices == 0)
    }

    @Test func overlappingSoundsAreSummed() {
        let mixer = HitMixer()
        var out = zeros(8)
        mixer.trigger(constant(0.25, 100))
        mixer.mix(&out, frames: 4)
        mixer.trigger(constant(0.25, 100), gain: 0.5)
        mixer.mix(&out, frames: 4)
        #expect(out[0] == floatToPcm16(0.375))
        #expect(mixer.activeVoices == 2)
    }

    @Test func sumIsClippedInsteadOfWrappingAround() {
        let mixer = HitMixer()
        for _ in 0..<4 { mixer.trigger(constant(0.6, 10)) }
        var out = zeros(8)
        mixer.mix(&out, frames: 4)
        #expect(out[0] == Int16.max)
    }

    @Test func oldestVoiceIsReplacedWhenFull() {
        let mixer = HitMixer(maxVoices: 2)
        var out = zeros(4)
        mixer.trigger(constant(0.1, 100))
        mixer.mix(&out, frames: 2)
        mixer.trigger(constant(0.2, 100))
        mixer.mix(&out, frames: 2)
        mixer.trigger(constant(0.4, 100))
        mixer.mix(&out, frames: 2)
        #expect(mixer.activeVoices == 2)
        #expect(out[0] == floatToPcm16(0.6))
    }

    @Test func clearStopsEverything() {
        let mixer = HitMixer()
        mixer.trigger(constant(0.5, 100))
        var first = zeros(4)
        mixer.mix(&first, frames: 2)
        mixer.trigger(constant(0.5, 100))
        mixer.clear()
        var out = [Int16](repeating: 1, count: 4)
        mixer.mix(&out, frames: 2)
        #expect(out.allSatisfy { $0 == 0 })
        #expect(mixer.activeVoices == 0)
    }

    @Test(.timeLimit(.minutes(1))) func triggersFromAnotherThreadAreNotLost() {
        let mixer = HitMixer(maxVoices: 64, maxPending: 64)
        let sound = constant(0.001, 1_000_000)
        let group = DispatchGroup()
        for _ in 0..<4 {
            DispatchQueue.global().async(group: group) {
                for _ in 0..<10 { mixer.trigger(sound) }
            }
        }
        var out = zeros(2)
        while group.wait(timeout: .now()) != .success { mixer.mix(&out, frames: 1) }
        mixer.mix(&out, frames: 1)
        #expect(mixer.activeVoices == 40)
    }

    @Test func themeSoundIsConvertedToOutputRateAndStereo() {
        let mono = [Int16](repeating: 16_384, count: 441)
        let sound = HitSound.fromPcm16(mono, channelCount: 1, fromRate: 44_100, toRate: 48_000)
        #expect(sound.sampleRate == 48_000)
        #expect(sound.frameCount == 480)
        #expect(sound.samples.allSatisfy { close($0, 0.5, 1e-6) })
    }

    @Test func linearResampleInterpolatesBetweenFrames() {
        let up = resampleLinear([0, 1, 2, 3], channelCount: 1, fromRate: 1, toRate: 2)
        #expect(up.count == 8)
        #expect(close(up[1], 0.5, 1e-6))
        #expect(close(up[5], 2.5, 1e-6))
        #expect(close(up[7], 3, 1e-6))
    }

    @Test func defaultClickIsShortAndDecays() {
        let click = HitSound.click(sampleRate: 48_000)
        #expect(click.frameCount == 1_920)
        let head = (0..<200).map { abs(click.samples[$0 * 2]) }.max()!
        let tail = (1_700..<1_920).map { abs(click.samples[$0 * 2]) }.max()!
        #expect(head > 0.3)
        #expect(tail < 0.01)
    }
}

@Suite struct OutputDeviceTests {
    @Test func codesMatchCalibrationStore() {
        #expect(OutputKind.allCases.map(\.code) == ["bluetooth", "wired", "usb", "speaker", "other"])
        #expect(OutputDevice(kind: .bluetooth, name: "Buds X").calibrationKey == "bluetooth:Buds X")
    }

    @Test func guessesHeadphonesOverSpeaker() {
        let speaker = OutputDevice(kind: .speaker, name: "Pixel")
        let wired = OutputDevice(kind: .wired, name: "Headset")
        let buds = OutputDevice(kind: .bluetooth, name: "Buds X")
        #expect(likelyActiveOutput([speaker]) == speaker)
        #expect(likelyActiveOutput([speaker, wired]) == wired)
        #expect(likelyActiveOutput([wired, speaker, buds]) == buds)
        #expect(likelyActiveOutput([OutputDevice]()) == nil)
    }

    @Test func hitSoundSwitches() {
        #expect(hitSoundAudible(enabled: true, playOnBluetooth: false, output: .speaker))
        #expect(hitSoundAudible(enabled: true, playOnBluetooth: false, output: nil))
        #expect(!hitSoundAudible(enabled: true, playOnBluetooth: false, output: .bluetooth))
        #expect(hitSoundAudible(enabled: true, playOnBluetooth: true, output: .bluetooth))
        #expect(!hitSoundAudible(enabled: false, playOnBluetooth: true, output: .speaker))
        #expect(!hitSoundAudible(enabled: false, playOnBluetooth: true, output: .bluetooth))
    }
}
