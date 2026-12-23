import RubatoCore
import Testing

@testable import RubatoAudio

@MainActor
@Suite(.timeLimit(.minutes(5)))
struct MusicPlayerTests {
    private static let pulseTimes = [0.5, 1.25, 2.0, 3.1, 4.0, 5.3, 6.0, 7.25]

    private func song(_ sampleRate: Int = 44_100, startSeconds: Int64 = 0, seconds: Double = 8, at times: [Double] = pulseTimes) -> DecodedPcm {
        DecodedPcm(
            sampleRate: sampleRate, startFrame: startSeconds * Int64(sampleRate),
            samples: Pulse.samples(sampleRate: sampleRate, seconds: seconds, at: times.map { $0 - Double(startSeconds) }))
    }

    private func player(_ pcm: DecodedPcm, _ output: OfflineOutput, envelope: GainEnvelope = .none) -> MusicPlayer {
        let player = MusicPlayer(pcm, envelope: envelope, host: output.host)
        output.onFrame = { [weak player] in _ = player?.songTimeAt($0) }
        return player
    }

    @Test(arguments: [(44_100, 48_000.0), (48_000, 48_000), (48_000, 44_100), (22_050, 48_000)] as [(Int, Double)])
    func clockTellsTheSongTimeOfEverySoundThatComesOut(_ sampleRate: Int, _ outputRate: Double) {
        let output = OfflineOutput(sampleRate: outputRate, latency: 0.012)
        let player = player(song(sampleRate), output)
        player.playFrom(0)
        output.run(8)
        let heard = Pulse.centers(output.left)
        #expect(heard.count == Self.pulseTimes.count)
        for (sample, time) in zip(heard, Self.pulseTimes) {
            let error = Double(player.songTimeAt(output.heardAt(sample))) / 1000 - time * 1000
            #expect(abs(error) < 0.1, "song time off by \(error) ms at \(time) s")
        }
    }

    @Test(arguments: [(0.5, 44_100), (0.75, 44_100), (0.5, 48_000), (0.75, 48_000)] as [(Float, Int)])
    func slowPlaybackMapsBackToTheOriginalSongTime(_ speed: Float, _ sampleRate: Int) {
        let output = OfflineOutput(latency: 0.012)
        let player = player(song(sampleRate), output)
        player.speed = speed
        player.playFrom(0)
        output.run(8 / Double(speed))
        let heard = Pulse.centers(output.left)
        #expect(heard.count == Self.pulseTimes.count)
        for (sample, time) in zip(heard, Self.pulseTimes) {
            let error = Double(player.songTimeAt(output.heardAt(sample))) / 1000 - time * 1000
            #expect(abs(error) < 3, "song time off by \(error) ms at \(time) s, speed \(speed)")
        }
    }

    @Test func slowPlaybackTakesProportionallyLonger() {
        let output = OfflineOutput()
        let player = player(song(), output)
        player.speed = 0.5
        player.playFrom(0)
        output.run(16)
        let heard = Pulse.centers(output.left)
        #expect(abs((heard.last! - heard.first!) / 48_000 - (7.25 - 0.5) * 2) < 0.01)
    }

    @Test func leadInRunsThroughNegativeTimeInSilence() {
        let output = OfflineOutput()
        let player = player(song(), output)
        player.playFrom(-2_000_000)
        output.run(1)
        #expect(abs(player.songTimeAt(output.now) + 2_000_000 - output.renderedUs) < 400)
        #expect(output.left.allSatisfy { $0 == 0 })
        output.run(2)
        let heard = Pulse.centers(output.left)
        #expect(heard.count == 1)
        #expect(abs(heard[0] / 48_000 - 2.5) < 0.006)
        #expect(abs(player.songTimeAt(output.heardAt(heard[0])) - 500_000) < 100)
    }

    @Test func startsAnywhereInsideADecodedRange() {
        let output = OfflineOutput()
        let player = player(song(startSeconds: 3, seconds: 4), output)
        #expect(player.songTimeAt(output.now) == 3_000_000)
        player.playFrom(3_900_000)
        output.run(3)
        let heard = Pulse.centers(output.left)
        #expect(heard.count == 3)
        for (sample, time) in zip(heard, [4_000_000, 5_300_000, 6_000_000] as [Int64]) {
            #expect(abs(player.songTimeAt(output.heardAt(sample)) - time) < 100)
        }
    }

    @Test(arguments: [Float(1), 0.5])
    func jumpingWhilePlayingKeepsTheClockOnTheSound(_ speed: Float) {
        let output = OfflineOutput(latency: 0.01)
        let player = player(song(), output)
        player.speed = speed
        player.playFrom(0)
        output.run(2.3)
        let jump = output.left.count
        player.playFrom(3_800_000)
        #expect(player.isPlaying)
        output.run(0.8)
        let heard = Pulse.centers(Array(output.left[jump...])).last! + Double(jump)
        let error = player.songTimeAt(output.heardAt(heard)) - 4_000_000
        #expect(abs(error) < 3_000, "off by \(error) us")
    }

    @Test func changingSpeedMidwayStartsOverAtTheNewSpeed() {
        let output = OfflineOutput()
        let player = player(song(), output)
        player.playFrom(0)
        output.run(1)
        player.speed = 0.75
        #expect(abs(player.songTimeAt(output.now) - output.renderedUs) < 400)
        let changed = output.left.count
        player.playFrom(1_000_000)
        output.run(2)
        let heard = Pulse.centers(Array(output.left[changed...]))
        #expect(heard.count == 2)
        for (sample, time) in zip(heard, [1_250_000, 2_000_000] as [Int64]) {
            #expect(abs(player.songTimeAt(output.heardAt(sample + Double(changed))) - time) < 3_000)
        }
    }

    @Test func clockWaitsUntilTheFirstSoundReachesTheListener() {
        let output = OfflineOutput(latency: 0.2)
        let player = player(song(), output)
        player.playFrom(1_000_000)
        #expect(!player.isClockLocked)
        #expect(player.songTimeAt(output.now) == 1_000_000)
        output.run(0.1)
        #expect(player.isClockLocked)
        #expect(player.songTimeAt(output.now) == 1_000_000)
        output.run(0.3)
        #expect(abs(player.songTimeAt(output.now) - 1_200_000) < 12_000)
    }

    @Test(arguments: [Float(1), 0.75, 0.5])
    func clockNeverGoesBackOrStutters(_ speed: Float) {
        let output = OfflineOutput(latency: 0.02, clockSkew: 1.0002)
        let player = player(song(), output)
        player.speed = speed
        player.playFrom(-500_000)
        var last = Int64.min
        var lastNow = output.now
        var worst = 0.0
        output.run(6) {
            let time = player.songTimeAt(output.now)
            #expect(time >= last)
            if last > -500_000 {
                worst = max(worst, abs(Double(time - last) - Double(output.now - lastNow) / 1000 * Double(speed)))
            }
            last = time
            lastNow = output.now
        }
        #expect(worst < 60, "a step was off by \(worst) us")
    }

    @Test func clockFollowsAnOutputThatDriftsFromTheSystemClock() {
        let output = OfflineOutput(latency: 0.02, clockSkew: 1.0005)
        let player = player(song(seconds: 60, at: [0.5, 59]), output)
        player.playFrom(0)
        var worst: Int64 = 0
        output.run(60) { worst = max(worst, abs(player.clockDeviationUs() ?? 0)) }
        #expect(worst < 1_000)
        let heard = Pulse.centers(output.left)
        #expect(abs(player.songTimeAt(output.heardAt(heard[1])) - 59_000_000) < 1_000)
    }

    @Test func pauseFreezesTheClockAndResumeRewinds() {
        let output = OfflineOutput()
        let player = player(song(), output)
        player.playFrom(0)
        output.run(3)
        player.pause()
        let paused = player.songTimeAt(output.now)
        #expect(!player.isPlaying)
        #expect(!player.isClockLocked)
        #expect(!output.host.isRunning)
        #expect(abs(paused - output.renderedUs) < 400)
        #expect(player.songTimeAt(output.now + 60_000 * msNanos) == paused)

        let resumed = output.left.count
        player.playFrom(paused - 2_000_000)
        output.run(1.5)
        let heard = Pulse.centers(Array(output.left[resumed...]))
        #expect(heard.count == 2)
        #expect(abs(player.songTimeAt(output.heardAt(heard[0] + Double(resumed))) - 1_250_000) < 100)
    }

    @Test func fadesOutOverTheLastSecondThenStaysSilentWhileTheClockRuns() {
        let rate = 48_000
        let tone = DecodedPcm(sampleRate: rate, startFrame: 0, samples: [Int16](repeating: 16_384, count: rate * 5 * 2))
        let output = OfflineOutput()
        let player = player(tone, output, envelope: .fadeInOut(inStartUs: 0, inEndUs: 500_000, outStartUs: 3_000_000, outEndUs: 4_000_000))
        player.playFrom(0)
        output.run(6)
        func level(_ seconds: Double) -> Float { output.left[Int(seconds * 48_000)] }
        #expect(abs(level(0.25) - 0.25) < 0.01)
        #expect(level(1) == 0.5)
        #expect(level(2.9) == 0.5)
        #expect(abs(level(3.5) - 0.25) < 0.01)
        #expect(abs(level(3.9) - 0.05) < 0.01)
        #expect(output.left[(4_050 * 48)...].allSatisfy { $0 == 0 })
        #expect(output.left == output.right)
        #expect(abs(player.songTimeAt(output.now) - output.renderedUs) < 400)
    }

    @Test func releasedPlayerStopsTheEngine() {
        let output = OfflineOutput()
        let player = player(song(), output)
        player.playFrom(0)
        output.run(0.5)
        player.release()
        player.release()
        #expect(!player.isPlaying)
        #expect(!output.host.isRunning)
    }

    @Test func withoutAnOutputTheSystemClockTakesOver() {
        let output = OfflineOutput(sampleRate: -1)
        let player = player(song(), output)
        player.playFrom(2_000_000)
        #expect(!player.hasAudio)
        #expect(player.isPlaying)
        #expect(player.songTimeAt(output.now + 1_500 * msNanos) == 3_500_000)
    }
}
