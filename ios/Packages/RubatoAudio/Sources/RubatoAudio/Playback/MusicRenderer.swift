import AVFoundation
import RubatoCore

final class RenderCycle: @unchecked Sendable {
    fileprivate(set) var sampleTime = 0.0
    fileprivate(set) var hostNanos: Int64 = 0

    func begin(sampleTime: Double, hostNanos: Int64) {
        self.sampleTime = sampleTime
        self.hostNanos = hostNanos
    }
}

final class MusicRenderer: @unchecked Sendable {
    static let maxFrames = 4096

    struct Observation {
        var generation: Int
        var segmentIndex: Int64
        var chainStart: Double
        var sampleTime: Double
        var hostNanos: Int64
    }

    private struct Command {
        var generation: Int
        var startFrame: Int64?
    }

    private struct Mailbox {
        var command: Command?
        var observation: Observation?
    }

    let sampleRate: Int
    private let reader: PcmReader
    private let envelope: GainEnvelope
    private let mailbox = RenderLocked(Mailbox())

    private var samples = [Int16](repeating: 0, count: maxFrames * DecodedPcm.channels)
    private var chainStart: Double?
    private var index: Int64 = 0
    private var segmentIndex: Int64 = 0
    private var generation = 0
    private var cursor: Int64?

    init(_ pcm: DecodedPcm, envelope: GainEnvelope) {
        sampleRate = pcm.sampleRate
        reader = PcmReader(pcm)
        self.envelope = envelope
    }

    var observation: Observation? { mailbox.withLock { $0.observation } }

    func play(generation: Int, startFrame: Int64) { post(Command(generation: generation, startFrame: startFrame)) }

    func silence(generation: Int) { post(Command(generation: generation, startFrame: nil)) }

    private func post(_ command: Command) {
        mailbox.withLock {
            $0.command = command
            $0.observation = nil
        }
    }

    func resetChain() {
        chainStart = nil
        index = 0
        cursor = nil
        mailbox.withLock { $0.observation = nil }
    }

    func render(_ frameCount: Int, into output: UnsafeMutableAudioBufferListPointer, cycle: RenderCycle) {
        let start = chainStart ?? cycle.sampleTime
        chainStart = start

        let command = mailbox.withLockIfAvailable { box -> Command? in
            defer { box.command = nil }
            return box.command
        }
        if let command = command ?? nil {
            generation = command.generation
            cursor = command.startFrame
            segmentIndex = index
        }

        var done = 0
        while done < frameCount {
            let frames = min(frameCount - done, Self.maxFrames)
            fill(frames, output, at: done)
            done += frames
        }
        index += Int64(frameCount)

        guard cursor != nil else { return }
        let observation = Observation(
            generation: generation, segmentIndex: segmentIndex, chainStart: start, sampleTime: cycle.sampleTime,
            hostNanos: cycle.hostNanos)
        _ = mailbox.withLockIfAvailable {
            if $0.command == nil { $0.observation = observation }
        }
    }

    private func fill(_ frames: Int, _ output: UnsafeMutableAudioBufferListPointer, at offset: Int) {
        guard let first = cursor else {
            for buffer in output {
                (buffer.mData!.assumingMemoryBound(to: Float.self) + offset).update(repeating: 0, count: frames)
            }
            return
        }
        reader.read(firstSongFrame: first, frames: frames, out: &samples)
        envelope.apply(&samples, frames: frames, firstSongFrame: first, sampleRate: sampleRate)
        copyStereo(samples, frames: frames, to: output, at: offset)
        cursor = first + Int64(frames)
    }
}

func copyStereo(_ samples: [Int16], frames: Int, to output: UnsafeMutableAudioBufferListPointer, at offset: Int) {
    samples.withUnsafeBufferPointer { source in
        for channel in 0..<min(output.count, DecodedPcm.channels) {
            let target = output[channel].mData!.assumingMemoryBound(to: Float.self) + offset
            for frame in 0..<frames { target[frame] = Float(source[frame * DecodedPcm.channels + channel]) / 32768 }
        }
    }
}
