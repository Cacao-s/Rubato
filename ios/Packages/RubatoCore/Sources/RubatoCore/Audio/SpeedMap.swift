import Foundation

public final class SpeedMap: @unchecked Sendable {
    public let startSourceFrame: Int64
    public let speed: Double
    public let sampleRate: Int

    private let lock = NSLock()
    private var outputFrames: [Int64] = []
    private var sourceFrames: [Double] = []

    public init(startSourceFrame: Int64, speed: Double, sampleRate: Int) {
        precondition(speed > 0, "speed must be > 0")
        precondition(sampleRate > 0, "sampleRate must be > 0")
        self.startSourceFrame = startSourceFrame
        self.speed = speed
        self.sampleRate = sampleRate
        outputFrames.reserveCapacity(256)
        sourceFrames.reserveCapacity(256)
    }

    public func record(outputFrame: Int64, sourceFrame: Double) {
        lock.lock()
        defer { lock.unlock() }
        if let last = outputFrames.last, outputFrame <= last { return }
        outputFrames.append(outputFrame)
        sourceFrames.append(sourceFrame)
    }

    public func sourceFrameAt(_ outputFrame: Double) -> Double { Double(startSourceFrame) + offsetAt(outputFrame) }

    public func sourceUsAt(_ outputUs: Int64) -> Int64 {
        let frame = sourceFrameAt(Double(outputUs * Int64(sampleRate)) / 1_000_000.0)
        return Int64((frame * 1_000_000.0 / Double(sampleRate)).rounded(.down))
    }

    private func offsetAt(_ outputFrame: Double) -> Double {
        lock.lock()
        defer { lock.unlock() }
        let n = outputFrames.count
        if n == 0 || outputFrame <= 0.0 { return outputFrame * speed }
        if outputFrame >= Double(outputFrames[n - 1]) {
            return sourceFrames[n - 1] + (outputFrame - Double(outputFrames[n - 1])) * speed
        }
        var low = 0
        var high = n - 1
        while high - low > 1 {
            let mid = (low + high) / 2
            if Double(outputFrames[mid]) <= outputFrame { low = mid } else { high = mid }
        }
        if outputFrame < Double(outputFrames[0]) {
            return sourceFrames[0] * outputFrame / Double(outputFrames[0])
        }
        let span = Double(outputFrames[high] - outputFrames[low])
        return sourceFrames[low]
            + (sourceFrames[high] - sourceFrames[low]) * (outputFrame - Double(outputFrames[low])) / span
    }
}
