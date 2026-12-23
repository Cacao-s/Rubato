/// Same sequence as `kotlin.random.Random(seed)`.
final class KotlinRandom {
    private var x: Int32
    private var y: Int32
    private var z: Int32 = 0
    private var w: Int32 = 0
    private var v: Int32
    private var addend: Int32

    init(_ seed: Int) {
        let seed1 = Int32(truncatingIfNeeded: seed)
        let seed2 = seed1 >> 31
        x = seed1
        y = seed2
        v = ~seed1
        addend = (seed1 << 10) ^ Int32(bitPattern: UInt32(bitPattern: seed2) >> 4)
        for _ in 0..<64 { _ = nextInt() }
    }

    func nextInt() -> Int32 {
        var t = x
        t ^= Int32(bitPattern: UInt32(bitPattern: t) >> 2)
        x = y
        y = z
        z = w
        let v0 = v
        w = v0
        t = (t ^ (t << 1)) ^ v0 ^ (v0 << 4)
        v = t
        addend &+= 362_437
        return t &+ addend
    }

    private func nextBits(_ count: Int) -> Int {
        Int(UInt32(bitPattern: nextInt()) >> UInt32(32 - count))
    }

    func nextInt(_ until: Int) -> Int { nextInt(0, until) }

    func nextInt(_ from: Int, _ until: Int) -> Int {
        let n = Int32(until - from)
        if n & -n == n { return from + nextBits(n.trailingZeroBitCount) }
        while true {
            let bits = Int32(bitPattern: UInt32(bitPattern: nextInt()) >> 1)
            let value = bits % n
            if bits &- value &+ (n - 1) >= 0 { return from + Int(value) }
        }
    }

    func nextFloat() -> Float { Float(nextBits(24)) / Float(1 << 24) }

    func nextDouble() -> Double {
        let high = nextBits(26)
        let low = nextBits(27)
        return Double(high << 27 + low) / Double(1 << 53)
    }
}
