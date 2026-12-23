import AVFoundation
import RubatoCore
import Testing

@testable import RubatoAudio

private typealias MallocLogger = @convention(c) (UInt32, UInt, UInt, UInt, UInt, UInt32) -> Void

nonisolated(unsafe) private var watchedThread: pthread_t?
nonisolated(unsafe) private var allocations = 0

#if DEBUG
private let optimized = false
#else
private let optimized = true
#endif

@Suite(.serialized, .enabled(if: optimized, "unoptimized code allocates; run with -c release"), .timeLimit(.minutes(5)))
struct RenderThreadTests {
    private func countAllocations(_ body: () -> Void) throws -> Int {
        let symbol = try #require(dlsym(UnsafeMutableRawPointer(bitPattern: -2), "malloc_logger"))
        let logger = symbol.assumingMemoryBound(to: MallocLogger?.self)
        let previous = logger.pointee
        watchedThread = pthread_self()
        allocations = 0
        logger.pointee = { type, _, _, _, _, _ in
            if type & 2 != 0, let watchedThread, pthread_equal(watchedThread, pthread_self()) != 0 { allocations += 1 }
        }
        body()
        logger.pointee = previous
        watchedThread = nil
        return allocations
    }

    private func buffer(_ sampleRate: Double) -> AVAudioPCMBuffer {
        let format = AVAudioFormat(standardFormatWithSampleRate: sampleRate, channels: 2)!
        let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 1_024)!
        buffer.frameLength = 1_024
        return buffer
    }

    @Test func theCounterSeesAnAllocation() throws {
        var kept: [Int] = []
        #expect(try countAllocations { kept = [Int](repeating: 1, count: 1_000) } > 0)
        #expect(kept.count == 1_000)
    }

    @Test func musicRendersWithoutAllocating() throws {
        let pcm = DecodedPcm(sampleRate: 44_100, startFrame: 0, samples: Pulse.samples(sampleRate: 44_100, seconds: 4, at: [1, 2]))
        let renderer = MusicRenderer(pcm, envelope: .fadeInOut(inStartUs: 0, inEndUs: 1_000_000, outStartUs: 2_000_000, outEndUs: 3_000_000))
        let buffer = buffer(44_100)
        let list = UnsafeMutableAudioBufferListPointer(buffer.mutableAudioBufferList)
        let cycle = RenderCycle()
        renderer.play(generation: 1, startFrame: -2_000)
        renderer.render(1_024, into: list, cycle: cycle)
        let count = try countAllocations {
            for i in 0..<200 {
                cycle.begin(sampleTime: Double(i) * 1_024, hostNanos: Int64(i))
                if i == 100 { renderer.play(generation: 2, startFrame: 50_000) }
                renderer.render(1_024, into: list, cycle: cycle)
            }
        }
        #expect(count == 0)
    }

    @Test func hitsRenderWithoutAllocating() throws {
        let renderer = HitRenderer(sampleRate: 48_000)
        let sound = HitSound.click(sampleRate: 48_000)
        let buffer = buffer(48_000)
        let list = UnsafeMutableAudioBufferListPointer(buffer.mutableAudioBufferList)
        renderer.mixer.trigger(sound)
        renderer.render(1_024, into: list)
        for _ in 0..<8 { renderer.mixer.trigger(sound) }
        #expect(try countAllocations { for _ in 0..<200 { renderer.render(1_024, into: list) } } == 0)
    }
}
