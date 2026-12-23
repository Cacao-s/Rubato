import Foundation
import RubatoCore
import Testing

@testable import RubatoAudio

@MainActor
@Suite(.serialized, .enabled(if: ProcessInfo.processInfo.environment["RUBATO_AUDIO_HARDWARE"] == "1"), .timeLimit(.minutes(5)))
struct OutputHardwareTests {
    @Test(arguments: [Float(1), 0.5])
    func clockIsSteadyOnTheRealOutputWhileMuted(_ speed: Float) async throws {
        let pcm = DecodedPcm(sampleRate: 44_100, startFrame: 0, samples: [Int16](repeating: 0, count: 44_100 * 2 * 12))
        let host = AudioEngineHost()
        let player = MusicPlayer(pcm, envelope: .none, host: host)
        player.speed = speed
        try host.start(.music, speed: speed)
        host.engine?.mainMixerNode.outputVolume = 0
        let begin = host.nanoClock()
        player.playFrom(0)
        let returned = host.nanoClock()
        var lockedAt: Int64?
        var last = Int64.min
        var worst: Int64 = 0
        while host.nanoClock() - begin < 8_000_000_000 {
            let time = player.songTimeAt(host.nanoClock())
            #expect(time >= last)
            last = time
            if lockedAt == nil && player.isClockLocked { lockedAt = host.nanoClock() }
            worst = max(worst, abs(player.clockDeviationUs() ?? 0))
            try await Task.sleep(for: .milliseconds(8))
        }
        let locked = try #require(lockedAt)
        print("speed \(speed): playFrom \((returned - begin) / 1_000) us, locked after \((locked - begin) / 1_000_000) ms, worst deviation \(worst) us, song \(last / 1_000) ms")
        #expect(worst < 1_000)
        player.release()
    }
}
