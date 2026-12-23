import Foundation
import Testing

@testable import RubatoGenerator

@Suite(.timeLimit(.minutes(2)))
struct ResamplerTests {
    private func resample(_ input: [Float], from rate: Int) -> [Float] {
        Resampler(fromRate: rate, toRate: 22_050).process(input)
    }

    @Test func outputLengthFollowsRatio() {
        for rate in [8_000, 11_025, 16_000, 22_050, 24_000, 32_000, 44_100, 48_000] {
            #expect(resample([Float](repeating: 0, count: 2 * rate), from: rate).count == 44_100, "rate \(rate)")
        }
        #expect(Resampler(fromRate: 44_100, toRate: 22_050).outputLength(44_101) == 22_051)
        #expect(Resampler(fromRate: 48_000, toRate: 22_050).outputLength(1) == 1)
        #expect(Resampler(fromRate: 48_000, toRate: 22_050).outputLength(0) == 0)
    }

    @Test func keepsSineFrequencyAndAmplitude() {
        for rate in [44_100, 48_000, 32_000, 16_000] {
            for freq in [440.0, 1_000.0, 5_000.0] where freq < Double(rate) / 2.0 * 0.8 {
                let out = resample(Synth.sine(freq, 2.0, rate, amp: 0.5), from: rate)
                let (amp, residual) = fitSine(out, freq, 22_050, skip: 2_205)
                #expect(abs(amp - 0.5) <= 0.005, "rate \(rate) freq \(freq) amplitude \(amp)")
                #expect(residual < 0.002, "rate \(rate) freq \(freq)")
            }
        }
    }

    @Test func removesFrequenciesAboveOutputNyquist() {
        for (rate, freq) in [(44_100, 15_000.0), (48_000, 14_000.0), (44_100, 12_500.0)] {
            let out = resample(Synth.sine(freq, 2.0, rate, amp: 0.5), from: rate)
            let level = rms(out, skip: 2_205) / (0.5 / 2.0.squareRoot())
            #expect(level < 1e-3, "rate \(rate) freq \(freq)")
        }
    }

    @Test func alignsTimeZero() {
        for rate in [44_100, 48_000, 32_000, 16_000] {
            var input = [Float](repeating: 0, count: rate)
            input[rate / 2] = 1
            let out = resample(input, from: rate)
            let peak = out.firstIndex(of: out.max()!)!
            #expect(peak == 11_025, "rate \(rate)")
            #expect(abs(Double(out[peak - 1]) - Double(out[peak + 1])) <= 1e-6, "rate \(rate) symmetry")
        }
    }

    @Test func keepsDcLevel() {
        let out = resample([Float](repeating: 0.3, count: 48_000), from: 48_000)
        #expect(out[1_000..<out.count - 1_000].allSatisfy { abs(Double($0) - 0.3) <= 1e-5 })
    }

    @Test func downmixAveragesChannels() {
        let pcm: [Int16] = [16_384, 16_384, 16_384, -16_384, -32_768, 0, 32_767, 32_767]
        let stereo = AnalysisAudio.downmix(pcm, channels: 2)
        #expect(stereo.count == 4)
        for (a, b) in zip(stereo, [0.5, 0, -0.5, 32_767 / 32_768] as [Float]) { #expect(abs(a - b) <= 1e-6) }
        let mono = AnalysisAudio.downmix([16_384, -32_768], channels: 1)
        #expect(mono.count == 2)
        for (a, b) in zip(mono, [0.5, -1] as [Float]) { #expect(abs(a - b) <= 1e-6) }
    }

    @Test func stereo44100BecomesMono22050() {
        let left = Synth.sine(1_000.0, 1.0, 44_100, amp: 0.4)
        let cancelled = AnalysisAudio.fromPcm16(
            Synth.toPcm16Stereo(left, left.map { -$0 }), channels: 2, sampleRate: 44_100)
        #expect(cancelled.count == 22_050)
        #expect(rms(cancelled, skip: 0) <= 1e-4)

        let same = AnalysisAudio.fromPcm16(Synth.toPcm16Stereo(left), channels: 2, sampleRate: 44_100)
        let (amp, residual) = fitSine(same, 1_000.0, 22_050, skip: 2_205)
        #expect(abs(amp - 0.4) <= 0.004)
        #expect(residual < 0.002)
    }

    @Test func readsBufferSliceWithoutCopy() {
        let left = Synth.sine(700.0, 1.3, 48_000, amp: 0.3)
        let right = Synth.sine(2_100.0, 1.3, 48_000, amp: 0.2)
        let pcm = Synth.toPcm16Stereo(left, right)
        let padded: [Int16] = [9_999, -9_999, 1, 2, 3, 4] + pcm + [7, 7]
        let fromBuffer = padded[6..<6 + pcm.count].withUnsafeBufferPointer {
            AnalysisAudio.fromPcm16($0, channels: 2, sampleRate: 48_000)
        }
        #expect(fromBuffer == AnalysisAudio.fromPcm16(pcm, channels: 2, sampleRate: 48_000))
    }

    @Test func at22050OnlyDownmixes() {
        let pcm = Synth.toPcm16Stereo(Synth.sine(300.0, 0.5, 22_050))
        #expect(
            AnalysisAudio.downmix(pcm, channels: 2) == AnalysisAudio.fromPcm16(pcm, channels: 2, sampleRate: 22_050))
    }

    private func fitSine(_ x: [Float], _ freq: Double, _ sr: Int, skip: Int) -> (Double, Double) {
        var ss = 0.0
        var sc = 0.0
        var cc = 0.0
        var xs = 0.0
        var xc = 0.0
        let step = 2.0 * Double.pi * freq
        for i in skip..<x.count - skip {
            let s = sin(step * Double(i) / Double(sr))
            let c = cos(step * Double(i) / Double(sr))
            ss += s * s
            sc += s * c
            cc += c * c
            xs += Double(x[i]) * s
            xc += Double(x[i]) * c
        }
        let det = ss * cc - sc * sc
        let a = (xs * cc - xc * sc) / det
        let b = (xc * ss - xs * sc) / det
        var res = 0.0
        for i in skip..<x.count - skip {
            let angle = step * Double(i) / Double(sr)
            let e = Double(x[i]) - a * sin(angle) - b * cos(angle)
            res += e * e
        }
        return ((a * a + b * b).squareRoot(), (res / Double(x.count - 2 * skip)).squareRoot())
    }

    private func rms(_ x: [Float], skip: Int) -> Double {
        var s = 0.0
        for v in x[skip..<x.count - skip] { s += Double(v) * Double(v) }
        return (s / Double(x.count - 2 * skip)).squareRoot()
    }
}
