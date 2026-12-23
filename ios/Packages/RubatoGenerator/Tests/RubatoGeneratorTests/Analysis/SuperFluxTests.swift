import Foundation
import RubatoCore
import Testing

@testable import RubatoGenerator

@Suite(.timeLimit(.minutes(2)))
struct SuperFluxTests {
    private let superFlux = SuperFlux()

    @Test func silenceHasNoOnsets() {
        let result = superFlux.analyze(Synth.silence(5.0))
        #expect(result.frameCount == 1_000)
        #expect(result.onsets.isEmpty)
        for band in OnsetBand.allCases { #expect(result.envelope(band).allSatisfy { $0 == 0 }) }
    }

    @Test func emptyInput() {
        let result = superFlux.analyze([])
        #expect(result.frameCount == 0)
        #expect(result.onsets.isEmpty)
    }

    @Test(arguments: [0, 0.01, 0.03] as [Float])
    func clickOnsetsWithinFiveMilliseconds(background: Float) {
        let times = [0.5, 1.13, 1.71, 2.4, 2.65, 3.05, 3.77, 4.2, 4.91, 5.5, 6.02, 6.6]
        var buf = Synth.whiteNoise(Int(7.5 * Double(Synth.sr)), background, seed: 5)
        for t in times { Synth.addClick(&buf, t) }
        let onsets = superFlux.analyze(buf).onsets(.full)
        if background == 0 { #expect(onsets.count == times.count) }
        for t in times {
            let error = nearestDistance(onsets.map(\.timeSec), t) * 1000.0
            #expect(error <= 5.0, "background \(background) click \(t)")
        }
    }

    @Test func toneBurstsLandInTheirBand() throws {
        let cases: [(Double, Double, OnsetBand)] = [(60.0, 1.0, .low), (1_000.0, 2.0, .mid), (8_000.0, 3.0, .high)]
        var buf = Synth.silence(4.0)
        for (freq, t, _) in cases { Synth.addToneBurst(&buf, freq, t, 0.4, amp: 0.5) }
        let result = superFlux.analyze(buf)
        for (freq, t, band) in cases {
            let near = result.onsets.filter { abs($0.timeSec - t) < 0.05 && $0.band != .full }
            let own = near.filter { $0.band == band }
            try #require(own.count == 1, "\(freq) Hz")
            #expect(abs(own[0].timeSec - t) <= 0.005, "\(freq) Hz time")
            let strongest = near.map(\.strength).max()
            #expect(near.first { $0.strength == strongest }?.band == band, "\(freq) Hz strongest band")
        }
        #expect(!result.onsets(.low).contains { $0.timeSec > 1.5 })
    }

    @Test func vibratoIsOneOnset() throws {
        let rate = Double(Synth.sr)
        var buf = Synth.silence(3.5)
        let start = Int(0.5 * rate)
        let length = Int(2.5 * rate)
        let ramp = 0.15 * rate
        var phase = 0.0
        for i in 0..<length {
            let t = Double(i) / rate
            let freq = 440.0 * pow(2.0, sin(2.0 * Double.pi * 6.0 * t) / 12.0)
            phase += 2.0 * Double.pi * freq / rate
            let env = min(1.0, Double(i) / (0.005 * rate), Double(length - i) / ramp)
            buf[start + i] += Float(0.5 * env * sin(phase))
        }
        let onsets = superFlux.analyze(buf).onsets(.full)
        try #require(onsets.count == 1)
        #expect(abs(onsets[0].timeSec - 0.5) <= 0.005)

        let plain = SuperFlux(SuperFluxConfig(maxFilterBands: 1)).analyze(buf).onsets(.full)
        #expect(plain.count > 1)
    }

    @Test func steadyWhiteNoiseOnlyGivesWeakOnsets() throws {
        let half = Synth.sr / 2
        var buf = Synth.silence(11.0)
        let noise = Synth.whiteNoise(10 * Synth.sr, 0.3, seed: 3)
        buf.replaceSubrange(half..<half + noise.count, with: noise)
        let onsets = superFlux.analyze(buf).onsets(.full)
        let first = try #require(onsets.first)
        #expect(abs(first.timeSec - 0.5) <= 0.005)
        for o in onsets where o.timeSec > 0.6 && o.timeSec < 10.4 {
            #expect(o.strength < 0.1 * first.strength, "at \(o.timeSec)")
        }

        var quiet = Synth.silence(11.0)
        quiet.replaceSubrange(half..<half + noise.count, with: Synth.whiteNoise(10 * Synth.sr, 0.01, seed: 3))
        #expect(superFlux.analyze(quiet).onsets(.full).count { $0.timeSec > 0.6 } <= 1)
    }

    @Test func hatsAreHighBandOnsets() {
        var buf = Synth.silence(4.0)
        let times = (0..<12).map { 0.5 + Double($0) * 0.25 }
        for t in times { Synth.addHat(&buf, t) }
        let high = superFlux.analyze(buf).onsets(.high)
        #expect(high.count == times.count)
        for (t, o) in zip(times, high) { #expect(abs(o.timeSec - t) <= 0.005) }
    }

    @Test func frameTimesAreFiveMilliseconds() {
        let result = superFlux.analyze(Synth.silence(1.0))
        #expect(result.frameRate == 200.0)
        #expect(result.frameCount == 200)
        #expect(abs(result.frameTimeSec(7) - (0.035 + 0.0075)) <= 1e-12)
    }
}
