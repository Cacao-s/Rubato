import Foundation
import Testing

@testable import RubatoGenerator

@Suite(.timeLimit(.minutes(2)))
struct FftTests {
    private func signals(_ size: Int) -> [(String, [Float])] {
        let r = KotlinRandom(size)
        var impulse = [Float](repeating: 0, count: size)
        impulse[size / 3] = 1
        return [
            ("random", (0..<size).map { _ in r.nextFloat() * 2 - 1 }),
            ("sine", (0..<size).map { Float(0.7 * sin(2.0 * Double.pi * 37.3 * Double($0) / Double(size) + 0.4)) }),
            ("impulse", impulse),
            ("dc", [Float](repeating: 0.25, count: size)),
        ]
    }

    private func directDft(_ x: [Float]) -> (re: [Double], im: [Double]) {
        let size = x.count
        let cosines = (0..<size).map { cos(2.0 * Double.pi * Double($0) / Double(size)) }
        let sines = (0..<size).map { sin(2.0 * Double.pi * Double($0) / Double(size)) }
        var re = [Double](repeating: 0, count: size / 2 + 1)
        var im = re
        for k in 0...size / 2 {
            var sr = 0.0
            var si = 0.0
            for n in 0..<size {
                let a = (k * n) % size
                sr += Double(x[n]) * cosines[a]
                si -= Double(x[n]) * sines[a]
            }
            re[k] = sr
            im[k] = si
        }
        return (re, im)
    }

    private func forward(_ x: [Float]) -> (re: [Float], im: [Float]) {
        var re = [Float](repeating: 0, count: x.count / 2 + 1)
        var im = re
        Radix2RealFft(x.count).forward(x, re: &re, im: &im)
        return (re, im)
    }

    private func worst(_ a: [Float], _ b: [Double]) -> Double { zip(a, b).map { abs(Double($0) - $1) }.max()! }

    @Test(arguments: [4, 16, 1024, 4096])
    func matchesDirectDft(size: Int) {
        for (name, x) in signals(size) {
            let got = forward(x)
            let want = directDft(x)
            let peak = zip(want.re, want.im).map { hypot($0, $1) }.max()!
            let tol = 1e-4 * max(peak, 1.0)
            #expect(worst(got.re, want.re) <= tol, "\(name) n=\(size) re")
            #expect(worst(got.im, want.im) <= tol, "\(name) n=\(size) im")
        }
    }

    @Test func matchesNaiveDft() {
        for (name, x) in signals(64) {
            let got = forward(x)
            let want = directDft(x)
            #expect(worst(got.re, want.re) <= 1e-4, "\(name) re")
            #expect(worst(got.im, want.im) <= 1e-4, "\(name) im")
        }
    }

    @Test(arguments: [2, 8, 1024, 4096])
    func inverseRestoresInput(size: Int) {
        let fft = Radix2RealFft(size)
        for (name, x) in signals(size) {
            var re = [Float](repeating: 0, count: size / 2 + 1)
            var im = re
            var y = [Float](repeating: 0, count: size)
            fft.forward(x, re: &re, im: &im)
            fft.inverse(re: re, im: im, output: &y)
            #expect(zip(x, y).map { abs(Double($0 - $1)) }.max()! <= 1e-5, "\(name) n=\(size)")
        }
    }

    @Test func rejectsSizeThatIsNotPowerOfTwo() async {
        await #expect(processExitsWith: .failure) { _ = Radix2RealFft(1000) }
        await #expect(processExitsWith: .failure) { _ = Radix2RealFft(1) }
    }
}
