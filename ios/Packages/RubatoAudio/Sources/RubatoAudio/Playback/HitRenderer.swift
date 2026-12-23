import AVFoundation
import RubatoCore

final class HitRenderer: @unchecked Sendable {
    static let maxFrames = 4096

    let sampleRate: Int
    let mixer = HitMixer()
    private var samples = [Int16](repeating: 0, count: maxFrames * DecodedPcm.channels)

    init(sampleRate: Int) {
        self.sampleRate = sampleRate
        mixer.trigger(HitSound(samples: [0, 0], sampleRate: sampleRate))
        mixer.mix(&samples, frames: Self.maxFrames)
    }

    func render(_ frameCount: Int, into output: UnsafeMutableAudioBufferListPointer) {
        var done = 0
        while done < frameCount {
            let frames = min(frameCount - done, Self.maxFrames)
            mixer.mix(&samples, frames: frames)
            copyStereo(samples, frames: frames, to: output, at: done)
            done += frames
        }
    }
}
