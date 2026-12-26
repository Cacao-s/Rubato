import RubatoCore
import Testing

@testable import RubatoKit

@MainActor
struct PlayControllerTests {
    private let audio = FakeAudio()
    private let vibration = FakeVibration()
    private let controller: PlayController
    private let scores = Scores()
    private let measured = Measured()
    private let buds = OutputDevice(kind: .bluetooth, name: "Buds")
    private let budsName = UiText(.output_named, .text(UiText(.output_bluetooth)), "Buds")

    @MainActor final class Scores { var all: [ScoreSummary] = [] }
    @MainActor final class Measured { var offsets = [OutputDevice(kind: .speaker, name: ""): 40] }

    init() {
        let silence = DecodedPcm(sampleRate: 1_000, startFrame: 0, samples: [Int16](repeating: 0, count: 70_000))
        let scores = scores
        let measured = measured
        controller = PlayController(
            song: PlayableSong(
                title: "recreate", artist: nil, pcm: silence, chart: DemoChart.build(),
                rangeStartMs: DemoChart.rangeStartMs, rangeEndMs: DemoChart.rangeEndMs, difficulty: 1),
            options: PlayOptions(), audio: audio, hitSoundFile: nil, vibration: vibration,
            latencyOf: { device in
                device.flatMap { measured.offsets[$0] }.map { OutputLatency(offsetMs: $0, basis: .measured) }
                    ?? OutputLatency(offsetMs: 200, basis: .preset)
            },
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
            (.outputChanged, UiText(.s6_reason_output_changed, .text(UiText(.output_speaker)))),
        ] {
            controller.start()
            game.interrupt(AudioInterruption(reason, output: audio.currentOutput))
            #expect(controller.phase == .paused(reason: text))
            #expect(controller.uncalibrated == nil)
        }
        controller.start()
        controller.onHostPaused()
        #expect(controller.phase == .paused(reason: UiText(.s6_reason_left)))
    }

    /// The points of a line feel lighter than its start, and what was missed is not felt at all.
    @Test func linesVibrateLighterAfterTheirStartAndMissesDoNot() throws {
        let game = controller.game
        let line = try #require(game.notes.lazy.compactMap { note -> LineNote? in if case .line(let line) = note { line } else { nil } }.first)
        controller.start()
        frame(at: Double(line.t) + controller.game.compensationMs + PlayController.judgeLagMs)
        #expect(vibration.hits.isEmpty)
        let y = Note.line(line).headY(game.sweep)
        controller.onTouch([TouchEvent(timeMs: Double(line.t), pointerId: 0, action: .down, x: line.x, y: y)])
        #expect(vibration.hits == [false])
        for point in line.points {
            controller.onTouch([TouchEvent(timeMs: Double(point.t - 1), pointerId: 0, action: .move, x: point.x, y: point.y(game.sweep))])
            frame(at: Double(point.t) + 60 + controller.game.compensationMs + PlayController.judgeLagMs)
        }
        #expect(vibration.hits == [false] + line.points.map { _ in true })
    }

    /// Judging with the latency of the headphones that were just unplugged would make every tap a miss.
    @Test func aCalibratedOutputBringsItsOwnLatency() {
        measured.offsets[buds] = 210
        controller.start()
        frame(at: 10_000)
        #expect(controller.judgeTime(0) == 9_960)
        game.interrupt(AudioInterruption(.outputChanged, output: buds))
        #expect(controller.phase == .paused(reason: UiText(.s6_reason_output_calibrated, .text(budsName))))
        #expect(controller.uncalibrated == nil)
        controller.resume()
        frame(at: 10_000)
        #expect(controller.judgeTime(0) == 9_790)
        #expect(controller.game.compensationMs == 210)
    }

    @Test func anUncalibratedOutputIsAskedAboutUntilTheGameGoesOn() {
        controller.start()
        game.interrupt(AudioInterruption(.outputChanged, output: buds))
        #expect(controller.phase == .paused(reason: nil))
        #expect(controller.uncalibrated == buds)
        #expect(controller.game.compensationMs == 200)
        controller.resume()
        #expect(controller.uncalibrated == nil)
        controller.pause()
        #expect(controller.uncalibrated == nil)
    }

    @Test func calibratingDuringThePauseChangesTheLatencyAndTheReason() {
        controller.start()
        game.interrupt(AudioInterruption(.outputChanged, output: buds))
        controller.calibrationClosed()
        #expect(controller.uncalibrated == buds)
        measured.offsets[buds] = 185
        controller.calibrationClosed()
        #expect(controller.uncalibrated == nil)
        #expect(controller.phase == .paused(reason: UiText(.s6_reason_output_calibrated, .text(budsName))))
        controller.resume()
        #expect(controller.game.compensationMs == 185)
    }

    @Test func anOutputChangedDuringThePauseCountsToo() {
        controller.start()
        controller.pause()
        game.interrupt(AudioInterruption(.outputChanged, output: buds))
        #expect(controller.phase == .paused(reason: nil))
        #expect(controller.uncalibrated == buds)
        game.interrupt(AudioInterruption(.becomingNoisy, output: audio.currentOutput))
        #expect(controller.phase == .paused(reason: UiText(.s6_reason_output_calibrated, .text(UiText(.output_speaker)))))
        #expect(controller.uncalibrated == nil)
        #expect(controller.game.compensationMs == 40)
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
