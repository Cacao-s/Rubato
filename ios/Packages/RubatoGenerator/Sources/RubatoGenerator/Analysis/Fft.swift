import Accelerate

/// Real FFT with `X[k] = Σ x[n]·e^(−2πikn/N)` for `k = 0...N/2`; the inverse divides by N, so
/// `inverse(forward(x)) == x`.
public protocol RealFft: AnyObject {
    var size: Int { get }

    /// `input` holds `size` samples; `re` and `im` receive `size / 2 + 1` bins.
    func forward(_ input: [Float], re: inout [Float], im: inout [Float])

    /// `re` and `im` hold `size / 2 + 1` bins; `output` receives `size` samples.
    func inverse(re: [Float], im: [Float], output: inout [Float])
}

public final class Radix2RealFft: RealFft {
    public let size: Int
    private let half: Int
    private let log2n: vDSP_Length
    private let setup: FFTSetup
    private let zr: UnsafeMutablePointer<Float>
    private let zi: UnsafeMutablePointer<Float>

    public init(_ size: Int) {
        precondition(size >= 2 && size & (size - 1) == 0, "size must be a power of two >= 2: \(size)")
        self.size = size
        half = size / 2
        log2n = vDSP_Length(size.trailingZeroBitCount)
        setup = vDSP_create_fftsetup(log2n, FFTRadix(kFFTRadix2))!
        zr = .allocate(capacity: half)
        zi = .allocate(capacity: half)
        zr.initialize(repeating: 0, count: half)
        zi.initialize(repeating: 0, count: half)
    }

    deinit {
        vDSP_destroy_fftsetup(setup)
        zr.deallocate()
        zi.deallocate()
    }

    public func forward(_ input: [Float], re: inout [Float], im: inout [Float]) {
        precondition(input.count >= size && re.count > half && im.count > half)
        var split = DSPSplitComplex(realp: zr, imagp: zi)
        input.withUnsafeBytes {
            vDSP_ctoz($0.assumingMemoryBound(to: DSPComplex.self).baseAddress!, 2, &split, 1, vDSP_Length(half))
        }
        vDSP_fft_zrip(setup, &split, 1, log2n, FFTDirection(FFT_FORWARD))
        var scale: Float = 0.5
        let dc = zr[0] * scale
        let nyquist = zi[0] * scale
        re.withUnsafeMutableBufferPointer { vDSP_vsmul(zr, 1, &scale, $0.baseAddress!, 1, vDSP_Length(half)) }
        im.withUnsafeMutableBufferPointer { vDSP_vsmul(zi, 1, &scale, $0.baseAddress!, 1, vDSP_Length(half)) }
        re[0] = dc
        im[0] = 0
        re[half] = nyquist
        im[half] = 0
    }

    public func inverse(re: [Float], im: [Float], output: inout [Float]) {
        precondition(re.count > half && im.count > half && output.count >= size)
        re.withUnsafeBufferPointer { zr.update(from: $0.baseAddress!, count: half) }
        im.withUnsafeBufferPointer { zi.update(from: $0.baseAddress!, count: half) }
        zi[0] = re[half]
        var split = DSPSplitComplex(realp: zr, imagp: zi)
        vDSP_fft_zrip(setup, &split, 1, log2n, FFTDirection(FFT_INVERSE))
        var scale = 1 / Float(size)
        output.withUnsafeMutableBytes {
            let out = $0.assumingMemoryBound(to: DSPComplex.self).baseAddress!
            vDSP_ztoc(&split, 1, out, 2, vDSP_Length(half))
        }
        output.withUnsafeMutableBufferPointer {
            vDSP_vsmul($0.baseAddress!, 1, &scale, $0.baseAddress!, 1, vDSP_Length(size))
        }
    }
}
