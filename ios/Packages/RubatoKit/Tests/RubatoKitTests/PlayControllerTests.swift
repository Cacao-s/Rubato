import RubatoCore
import Testing

@testable import RubatoKit

@MainActor
struct PlayControllerTests {
    private let audio = FakeAudio()
    private let controller: PlayController
    private let scores = Scores()

    @MainActor final class Scores { var all: [ScoreSummary] = [] }

    init() {
        let silence = DecodedPcm(sampleRate: 1_000, startFrame: 0, samples: [Int16](repeating: 0, count: 70_000))
        let scores = scores
        controller = PlayController(
            song: PlayableSong(
                title: "recreate", artist: nil, pcm: silence, chart: DemoChart.build(),
                rangeStartMs: DemoChart.rangeStartMs, rangeEndMs: DemoChart.rangeEndMs, difficulty: 1),
            options: PlayOptions(compensationMs: 40), audio: audio, hitSoundFile: nil,
            onFinished: { scores.all.append($0) })
    }

    private var game: FakeGameAudio { audio.games[0] }

    private func frame(at ms: Double) {
        game.songUs = Int64(ms * 1000)
        controller.renderFrame(presentNanos: 0)
    }

    /// The screen may be torn down and built again while paused: the game and its player stay.
    @Test func pausedGameResumesAfterTheScreenIsRebuilt() {
        controller.start()
        #expect(controller.phase == .playing)
        frame(at: 1_500)
        controller.pause()
        #expect(controller.phase == .paused(reason: nil))
        #expect(!game.playing && !game.released)
        controller.resume()
        #expect(controller.phase == .playing)
        #expect(game.playing)
        controller.quit()
        controller.release()
        #expect(game.released)
    }

    @Test func resumingRewindsAndCountsDownToThePausePoint() {
        controller.start()
        frame(at: 10_300)
        controller.pause()
        #expect(controller.pausedAtMs == 10_300)
        controller.resume()
        let resumedAt = Double(game.songUs) / 1000
        #expect(resumedAt < 10_300)
        frame(at: resumedAt + 10)
        #expect(controller.scene.frame.countdownEndMs == 10_300)
    }

    @Test func aCallBlocksTheStartAndExplainsItWhenPaused() {
        audio.games[0].allowed = false
        controller.start()
        #expect(controller.phase == .blocked(notice: UiText(.s5_call_notice)))
        audio.games[0].allowed = true
        controller.start()
        controller.pause()
        audio.games[0].allowed = false
        controller.resume()
        #expect(controller.phase == .paused(reason: nil, notice: UiText(.s5_call_notice)))
    }

    @Test func interruptionsPauseWithTheirReason() {
        for (reason, text) in [
            (AudioInterruptionReason.focusLoss, UiText(.s6_reason_focus_loss)),
            (.focusLossTransient, UiText(.s6_reason_call)), (.becomingNoisy, UiText(.s6_reason_noisy)),
            (.outputChanged, UiText(.s6_reason_output_changed, "bluetooth Buds")),
        ] {
            controller.start()
            game.interrupt(AudioInterruption(reason, output: OutputDevice(kind: .bluetooth, name: "Buds")))
            #expect(controller.phase == .paused(reason: text))
        }
        controller.start()
        controller.onHostPaused()
        #expect(controller.phase == .paused(reason: UiText(.s6_reason_left)))
    }

    @Test func aTapOnTimeScoresAndSounds() {
        controller.start()
        frame(at: 1_990)
        let sweep = controller.game.sweep
        let judged = controller.judgeTime(0)
        #expect(judged == 1_950)
        game.songUs = 2_040_000
        controller.onTouch([
            TouchEvent(timeMs: controller.judgeTime(0), pointerId: 1, action: .down, x: 0.3, y: sweep.yAt(2_000.0))
        ])
        #expect(game.hits == [1])
        frame(at: 2_050)
        #expect(controller.scene.frame.combo == 1)
    }

    @Test func finishesOnceAfterTheRangeAndReportsTheScore() async throws {
        controller.start()
        frame(at: controller.game.endMs + 5_000)
        controller.renderFrame(presentNanos: 0)
        let scores = scores
        try await waitUntil("score") { !scores.all.isEmpty }
        #expect(controller.phase == .finished)
        #expect(scores.all.count == 1)
        #expect(scores.all[0].score == 0)
        #expect(!controller.renderFrame(presentNanos: 0))
    }

    @Test func pausedPictureStandsStill() {
        var wakeUps = 0
        controller.onRenderNeeded = { wakeUps += 1 }
        controller.start()
        #expect(controller.renderFrame(presentNanos: 0))
        controller.pause()
        #expect(!controller.renderFrame(presentNanos: 0))
        #expect(wakeUps == 2)
    }
}
