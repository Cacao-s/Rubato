import RubatoCore
import Testing

@testable import RubatoAudio

@MainActor
@Suite(.timeLimit(.minutes(5)))
struct GameAudioTests {
    private let output = OfflineOutput()
    private let session = FakeAudioSession()

    @MainActor
    final class Log {
        var interruptions: [AudioInterruptionMonitor.Interruption] = []
        var reasons: [AudioInterruptionMonitor.Reason] { interruptions.map(\.reason) }
    }

    private let log = Log()

    private func game(music: Bool = true) -> GameAudio {
        let pcm = DecodedPcm(sampleRate: 44_100, startFrame: 0, samples: Pulse.samples(sampleRate: 44_100, seconds: 4, at: [1, 2, 3]))
        let log = log
        let game = GameAudio(music ? pcm : nil, envelope: .none, host: output.host, session: session) { log.interruptions.append($0) }
        output.onFrame = { [weak game] in _ = game?.songTimeAt($0) }
        return game
    }

    @Test func playsMusicAndHitsThroughOneOutput() throws {
        let game = game()
        game.hitSounds.sound = HitSound(samples: [Float](repeating: 0.25, count: 480 * 2), sampleRate: 48_000)
        try game.playFrom(0)
        output.run(1.5)
        let pressed = output.left.count
        game.hit()
        output.run(1)
        #expect(abs(output.left[pressed] - 0.25) < 0.001)
        let pulses = Pulse.centers(output.left, threshold: 0.3)
        #expect(pulses.count == 2)
        #expect(abs(game.songTimeAt(output.heardAt(pulses[1])) - 2_000_000) < 100)
        #expect(game.hasMusic)
    }

    @Test func aCallInProgressIsReportedAndNothingStarts() {
        let game = game()
        session.refusal = AudioFocusException(.inUseByCall)
        #expect { try game.playFrom(0) } throws: { ($0 as? AudioFocusException)?.reason == .inUseByCall }
        #expect(!game.isPlaying)
        #expect(!output.host.isRunning)
        session.refusal = nil
        #expect(throws: Never.self) { try game.playFrom(0) }
        #expect(game.isPlaying)
    }

    @Test(arguments: [
        (AudioSessionEvent.interruptionBegan, AudioInterruptionMonitor.Reason.focusLossTransient),
        (.routeDisconnected, .becomingNoisy),
        (.mediaServicesReset, .mediaServicesReset),
    ])
    func systemInterruptionsPauseFirstAndNeverResume(_ event: AudioSessionEvent, _ reason: AudioInterruptionMonitor.Reason) throws {
        let game = game()
        try game.playFrom(0)
        output.run(1)
        session.send(event)
        #expect(!game.isPlaying)
        #expect(!output.host.isRunning)
        #expect(log.reasons == [reason])
        let paused = game.songTimeAt(output.now)
        #expect(game.songTimeAt(output.now + 5_000 * msNanos) == paused)
        try game.playFrom(paused)
        #expect(game.isPlaying)
    }

    @Test func unplugFallsBackToTheSpeakerAndSaysSo() throws {
        let game = game()
        try game.playFrom(0)
        session.currentOutput = OutputDevice(kind: .speaker, name: "")
        session.send(.routeChanged)
        session.send(.routeChanged)
        #expect(log.interruptions == [.init(reason: .becomingNoisy, output: OutputDevice(kind: .speaker, name: ""))])
        #expect(!game.isPlaying)
        #expect(game.outputDevice?.kind == .speaker)
    }

    @Test func connectingBluetoothChangesTheOutputAndSilencesHits() throws {
        let game = game()
        try game.playFrom(0)
        #expect(game.hitSounds.isAudible)
        let buds = OutputDevice(kind: .bluetooth, name: "Buds")
        session.currentOutput = buds
        session.send(.routeChanged)
        #expect(log.interruptions == [.init(reason: .outputChanged, output: buds)])
        #expect(!game.hitSounds.isAudible)
    }

    @Test func routeNoticesWithoutANewDeviceAreIgnored() throws {
        let game = game()
        try game.playFrom(0)
        session.send(.routeChanged)
        #expect(game.isPlaying)
        #expect(log.interruptions.isEmpty)
    }

    @Test func leavingTheAppPauses() throws {
        let game = game()
        try game.playFrom(0)
        game.onHostPaused()
        #expect(!game.isPlaying)
        #expect(log.reasons == [.hostPaused])
    }

    @Test func withoutMusicTheClockIsTheSystemClockAndHitsStillSound() throws {
        let game = game(music: false)
        #expect(!game.hasMusic)
        try game.playFrom(-1_000_000)
        #expect(game.isClockLocked)
        #expect(game.songTimeAt(output.now + 1_500 * msNanos) == 500_000)
        game.hit()
        output.run(0.1)
        #expect(output.left.contains { abs($0) > 0.1 })
    }

    @Test func releaseGivesTheSessionBack() throws {
        let game = game()
        try game.playFrom(0)
        #expect(session.active.count == 1)
        game.release()
        #expect(session.active.isEmpty)
        #expect(!output.host.isRunning)
        session.send(.interruptionBegan)
        #expect(log.interruptions.isEmpty)
    }

    @Test func calibrationBeatsLandOnTheirSongTimes() throws {
        let log = log
        let run = CalibrationRun(host: output.host, session: session) { log.interruptions.append(.init(reason: $0, output: nil)) }
        output.onFrame = { [weak run] in _ = run?.songTimeMs($0) }
        try run.start()
        #expect(run.device == session.currentOutput)
        output.run(4)
        #expect(run.isClockLocked)
        let onsets = output.left.indices.filter { i in abs(output.left[i]) > 0.05 && output.left[max(0, i - 2_400)..<i].allSatisfy { abs($0) <= 0.05 } }
        #expect(onsets.count == 6)
        for (onset, beat) in zip(onsets, CalibrationTrack.beatTimesMs) {
            #expect(abs(run.songTimeMs(output.heardAt(Double(onset))) - beat) < 0.1)
        }
        session.send(.interruptionBegan)
        #expect(log.reasons == [.focusLossTransient])
        run.release()
        #expect(session.active.isEmpty)
    }
}
