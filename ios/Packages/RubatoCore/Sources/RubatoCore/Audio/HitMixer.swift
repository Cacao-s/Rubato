import Foundation

public final class HitSound: Sendable {
    public let samples: [Float]
    public let sampleRate: Int

    public init(samples: [Float], sampleRate: Int) {
        self.samples = samples
        self.sampleRate = sampleRate
    }

    public var frameCount: Int { samples.count / 2 }

    public static func fromPcm16(_ pcm: [Int16], channelCount: Int, fromRate: Int, toRate: Int) -> HitSound {
        precondition(channelCount >= 1, "channelCount must be positive")
        let frames = pcm.count / channelCount
        var stereo = [Float](repeating: 0, count: frames * 2)
        for f in 0..<frames {
            let left = Float(pcm[f * channelCount]) / 32768
            let right = channelCount == 1 ? left : Float(pcm[f * channelCount + 1]) / 32768
            stereo[f * 2] = left
            stereo[f * 2 + 1] = right
        }
        return HitSound(
            samples: resampleLinear(stereo, channelCount: 2, fromRate: fromRate, toRate: toRate), sampleRate: toRate)
    }

    public static func click(
        sampleRate: Int, durationMs: Int = 40, frequencyHz: Double = 1_600.0, gain: Float = 0.6
    ) -> HitSound {
        let frames = sampleRate * durationMs / 1_000
        var out = [Float](repeating: 0, count: frames * 2)
        let decayPerSecond = 1_000.0 / Double(durationMs) * 5
        for f in 0..<frames {
            let t = Double(f) / Double(sampleRate)
            let v = Float(sin(2 * Double.pi * frequencyHz * t) * exp(-decayPerSecond * t) * Double(gain))
            out[f * 2] = v
            out[f * 2 + 1] = v
        }
        return HitSound(samples: out, sampleRate: sampleRate)
    }
}

public func resampleLinear(_ src: [Float], channelCount: Int, fromRate: Int, toRate: Int) -> [Float] {
    precondition(fromRate > 0 && toRate > 0, "sample rates must be positive")
    if fromRate == toRate { return src }
    let inFrames = src.count / channelCount
    if inFrames == 0 { return [] }
    let outFrames = (inFrames * toRate + fromRate - 1) / fromRate
    var out = [Float](repeating: 0, count: outFrames * channelCount)
    let step = Double(fromRate) / Double(toRate)
    for f in 0..<outFrames {
        let pos = Double(f) * step
        let i = min(Int(pos), inFrames - 1)
        let j = min(i + 1, inFrames - 1)
        let t = Float(pos - Double(i))
        for c in 0..<channelCount {
            let a = src[i * channelCount + c]
            let b = src[j * channelCount + c]
            out[f * channelCount + c] = a + (b - a) * t
        }
    }
    return out
}

public final class HitMixer: @unchecked Sendable {
    private let maxVoices: Int
    private let maxPending: Int
    private let lock = NSLock()
    private var pendingSounds: [HitSound?]
    private var pendingGains: [Float]
    private var pendingCount = 0

    private var voiceSounds: [HitSound?]
    private var voicePositions: [Int]
    private var voiceGains: [Float]
    private var voiceCount = 0
    private var mixBuffer: [Float] = []

    public init(maxVoices: Int = 16, maxPending: Int = 32) {
        self.maxVoices = maxVoices
        self.maxPending = maxPending
        pendingSounds = Array(repeating: nil, count: maxPending)
        pendingGains = Array(repeating: 0, count: maxPending)
        voiceSounds = Array(repeating: nil, count: maxVoices)
        voicePositions = Array(repeating: 0, count: maxVoices)
        voiceGains = Array(repeating: 0, count: maxVoices)
    }

    public var activeVoices: Int { voiceCount }

    public func trigger(_ sound: HitSound, gain: Float = 1) {
        lock.lock()
        defer { lock.unlock() }
        if pendingCount == maxPending { return }
        pendingSounds[pendingCount] = sound
        pendingGains[pendingCount] = gain
        pendingCount += 1
    }

    public func clear() {
        lock.lock()
        for i in pendingSounds.indices { pendingSounds[i] = nil }
        pendingCount = 0
        lock.unlock()
        for i in voiceSounds.indices { voiceSounds[i] = nil }
        voiceCount = 0
    }

    public func mix(_ out: inout [Int16], frames: Int) {
        lock.lock()
        for i in 0..<pendingCount {
            startVoice(pendingSounds[i]!, pendingGains[i])
            pendingSounds[i] = nil
        }
        pendingCount = 0
        lock.unlock()
        let samples = frames * 2
        if voiceCount == 0 {
            for i in 0..<samples { out[i] = 0 }
            return
        }
        if mixBuffer.count < samples { mixBuffer = Array(repeating: 0, count: samples) }
        for i in 0..<samples { mixBuffer[i] = 0 }
        var v = 0
        while v < voiceCount {
            let sound = voiceSounds[v]!
            let position = voicePositions[v]
            let gain = voiceGains[v]
            let n = min(frames, sound.frameCount - position)
            let from = position * 2
            sound.samples.withUnsafeBufferPointer { src in
                for i in 0..<(n * 2) { mixBuffer[i] += src[from + i] * gain }
            }
            if position + n >= sound.frameCount {
                removeVoice(v)
            } else {
                voicePositions[v] = position + n
                v += 1
            }
        }
        for i in 0..<samples { out[i] = floatToPcm16(mixBuffer[i]) }
    }

    private func startVoice(_ sound: HitSound, _ gain: Float) {
        if voiceCount == maxVoices {
            var oldest = 0
            for i in 1..<max(voiceCount, 1) where voicePositions[i] > voicePositions[oldest] { oldest = i }
            removeVoice(oldest)
        }
        voiceSounds[voiceCount] = sound
        voicePositions[voiceCount] = 0
        voiceGains[voiceCount] = gain
        voiceCount += 1
    }

    private func removeVoice(_ index: Int) {
        let last = voiceCount - 1
        voiceSounds[index] = voiceSounds[last]
        voicePositions[index] = voicePositions[last]
        voiceGains[index] = voiceGains[last]
        voiceSounds[last] = nil
        voiceCount = last
    }
}
