import Foundation
import Combine
import RubatoCore
import RubatoRender

public enum PlayPhase: Equatable, Sendable {
    case loading
    case playing
    case paused(reason: UiText?, notice: UiText? = nil)
    /// The game could not start, for example during a call.
    case blocked(notice: UiText)
    case finished
}

/// One played game, S5 and S6. It outlives its screen: `AppModel` releases it when the game is over.
///
/// The screen calls `renderFrame(presentNanos:)` for every display frame and draws `scene`;
/// when it returns false the picture stands still until `phase` changes.
@MainActor
public final class PlayController: ObservableObject {
    public static let judgeLagMs = 50.0
    static let softHitGain: Float = 0.63

    public let song: PlayableSong
    public let options: PlayOptions
    /// Started from S8: no record is kept and leaving returns to the editor.
    public let isTrial: Bool
    public let game: PlayGame
    public let scene: PlayScene
    public private(set) var audio: (any GameAudio)!

    @Published public private(set) var phase = PlayPhase.loading {
        didSet { onRenderNeeded?() }
    }

    /// Called whenever `phase` changes, so a display link that stopped can start again.
    public var onRenderNeeded: (() -> Void)?
    public private(set) var pausedAtMs = -Double.infinity
    /// The output that took over since the game last played, when it has no calibration of its own.
    @Published public private(set) var uncalibrated: OutputDevice?

    private let onFinished: @MainActor (ScoreSummary) -> Void
    private let now: () -> Int64
    private var resumeFromMs: Double
    private let latencyOf: @MainActor (OutputDevice?) -> OutputLatency
    private let vibration: (any HitVibration)?
    private var output: OutputDevice?
    private var playedOutput: OutputDevice?
    private let renderCues = PlayGame.HitCount()
    private let touchCues = PlayGame.HitCount()
    private var finishPosted = false

    init(
        song: PlayableSong, options: PlayOptions, audio system: any AudioSystem, hitSoundFile: URL?,
        isTrial: Bool = false, vibration: (any HitVibration)? = nil,
        latencyOf: @escaping @MainActor (OutputDevice?) -> OutputLatency,
        now: @escaping () -> Int64 = HostClock.now, onFinished: @escaping @MainActor (ScoreSummary) -> Void
    ) {
        self.song = song
        self.options = options
        self.isTrial = isTrial
        self.now = now
        self.onFinished = onFinished
        self.latencyOf = latencyOf
        self.vibration = vibration
        output = system.currentOutput
        game = PlayGame(
            chart: song.chart, rangeStartMs: song.rangeStartMs, rangeEndMs: song.rangeEndMs, judgeConfig: JudgeConfig(),
            tPre: .onePass, compensationMs: Double(latencyOf(output).offsetMs))
        scene = PlayScene(game: game, silent: song.pcm == nil)
        resumeFromMs = game.leadStartMs
        audio = system.gameAudio(
            song.pcm,
            envelope: .fadeInOut(
                inStartUs: Int64(game.leadStartMs * 1000), inEndUs: song.rangeStartMs * 1000,
                outStartUs: song.rangeEndMs * 1000, outEndUs: Int64(game.endMs * 1000)),
            options: options, hitSoundFile: hitSoundFile,
            onInterrupted: { [weak self] in self?.onInterrupted($0) })
    }

    // MARK: Game

    public func start() { restart() }

    public func restart() {
        game.restart()
        finishPosted = false
        resumeFromMs = game.leadStartMs
        pausedAtMs = -Double.infinity
        play()
    }

    public func resume() {
        if case .paused = phase { play() }
    }

    private func play() {
        guard audio.playFrom(Int64(resumeFromMs * 1000)) else {
            if case .paused(let reason, _) = phase {
                phase = .paused(reason: reason, notice: UiText(.s5_call_notice))
            } else {
                phase = .blocked(notice: UiText(.s5_call_notice))
            }
            return
        }
        vibration?.prepare()
        playedOutput = audio.outputDevice
        use(playedOutput)
        game.resume(fromJudgeMs: resumeFromMs - game.compensationMs - Self.judgeLagMs, countdownEndMs: pausedAtMs)
        phase = .playing
    }

    public func pause(_ reason: UiText? = nil) {
        guard phase == .playing else { return }
        let active = game.pause()
        audio.pause()
        let now = Double(audio.songTimeAt(now())) / 1000
        pausedAtMs = now
        resumeFromMs = ResumeRule.resumeFromMs(
            pauseMs: now, passMs: game.sweep.passMs, tPre: game.tPre, activeStartsMs: active,
            sessionStartMs: game.leadStartMs)
        phase = .paused(reason: reason)
    }

    public func onBack() {
        switch phase {
        case .playing: pause()
        case .paused: resume()
        default: break
        }
    }

    public func quit() {
        audio.pause()
        phase = .finished
    }

    public func setSceneLabels(difficulty: String, silentLabel: String) {
        scene.difficultyLabel = difficulty
        scene.silentLabel = silentLabel
    }

    /// The app left the foreground.
    public func onHostPaused() { pause(UiText(.s6_reason_left)) }

    func release() { audio.release() }

    private func finish() {
        guard phase == .playing else { return }
        let summary = game.finish()
        audio.pause()
        phase = .finished
        onFinished(summary)
    }

    private func onInterrupted(_ interruption: AudioInterruption) {
        let moved = interruption.output != output
        let basis = use(interruption.output)
        switch interruption.reason {
        case .focusLoss: pause(UiText(.s6_reason_focus_loss))
        case .focusLossTransient: pause(UiText(.s6_reason_call))
        case .becomingNoisy where phase == .playing: pause(UiText(.s6_reason_noisy))
        case .becomingNoisy, .outputChanged:
            var reason: UiText?
            if moved, basis == .measured {
                reason = calibratedReason
            } else if uncalibrated == nil {
                reason = UiText(.s6_reason_output_changed, .text(outputName(output)))
            }
            if case .paused = phase, moved { phase = .paused(reason: reason) } else { pause(reason) }
        }
    }

    // MARK: Latency

    private var calibratedReason: UiText { UiText(.s6_reason_output_calibrated, .text(outputName(output))) }

    /// S10 was opened from the pause menu and closed again.
    func calibrationClosed() {
        let asked = uncalibrated != nil
        if use(output) == .measured, asked, case .paused = phase { phase = .paused(reason: calibratedReason) }
    }

    @discardableResult
    private func use(_ device: OutputDevice?) -> OutputLatency.Basis {
        let latency = latencyOf(device)
        output = device
        game.compensationMs = Double(latency.offsetMs)
        uncalibrated = latency.basis == .preset && device != playedOutput ? device : nil
        return latency.basis
    }

    #if DEBUG
        /// Acts as if `device` had just taken over the sound: a simulator cannot switch outputs.
        public func pretendOutput(_ device: OutputDevice) { onInterrupted(AudioInterruption(.outputChanged, output: device)) }
    #endif

    // MARK: Touch

    /// Song time used for judging a touch at a `HostClock` time, in milliseconds.
    public func judgeTime(_ nanos: Int64) -> Double { Double(audio.songTimeAt(nanos)) / 1000 - game.compensationMs }

    /// Touches of one system event, their times from `judgeTime(_:)`.
    public func onTouch(_ events: [TouchEvent]) {
        guard phase == .playing else { return }
        touchCues.clear()
        game.onTouch(events, cues: touchCues)
        playCues(touchCues)
    }

    /// The system took the touches away.
    public func onTouchCancelled() { pause(UiText(.s6_reason_touch_cancelled)) }

    private func playCues(_ cues: PlayGame.HitCount) {
        for _ in 0..<min(cues.normal, 2) { audio.hit(1) }
        if cues.soft > 0 { audio.hit(Self.softHitGain) }
        if cues.normal + cues.soft > 0 { vibration?.hit(soft: cues.normal == 0) }
    }

    // MARK: Frames

    /// Judges up to now and fills `scene` for a frame seen at `presentNanos`. False: nothing moves, stop the loop.
    @discardableResult
    public func renderFrame(presentNanos: Int64) -> Bool {
        let live = phase == .playing
        scene.displayMs = Double(audio.songTimeAt(presentNanos)) / 1000
        renderCues.clear()
        game.advance({ Double(audio.songTimeAt(now())) / 1000 - game.compensationMs - Self.judgeLagMs }, cues: renderCues)
        playCues(renderCues)
        game.snapshot(scene.frame, displayMs: scene.displayMs)
        if scene.frame.running, scene.displayMs >= game.endMs, !finishPosted {
            finishPosted = true
            Task { [weak self] in self?.finish() }
        }
        return live
    }
}
