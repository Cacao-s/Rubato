import Foundation
import Combine
import RubatoCore
import RubatoEditing
import RubatoGenerator

public enum EditMode: Sendable {
    case add
    case remove
}

public enum EditPanel: Sendable {
    case none
    case density
    case range
}

public enum SongState: Equatable, Sendable {
    case loading(progress: Float)
    case ready
    case missing
}

/// A note that could not be added, shown for a moment together with what blocks it.
public struct RejectMark: Equatable, Sendable {
    public let note: Note
    public let blockers: [Note]
    public let message: UiText
    public let untilNanos: Int64
}

/// S16 inside the editor: the song of a draft no longer looks like the recorded one.
public struct EditorSongMismatch: Equatable, Sendable {
    public let recordedTitle: String?
    public let recordedDurationMs: Int64
    public let foundTitle: String?
    public let foundDurationMs: Int64
    public let mismatch: SongMismatch
}

public struct ExtendProgress: Equatable, Sendable {
    /// Counts from 0.
    public let segment: Int
    public let total: Int
    public let fraction: Float
}

/// What the editor needs from the rest of the app.
struct EditorServices {
    var files: SongFiles
    var decoder: any SongDecoding
    var audio: any AudioSystem
    var generator: any ChartGenerating
    var background: any BackgroundRunning
    var charts: any ChartStore
    var drafts: any EditDraftStore
}

/// One visit to S8 with its panels S30, S31 and dialogs S16, S32, S33.
///
/// The screen calls `tick()` for every display frame.
@MainActor
public final class EditorController: ObservableObject {
    public static let longPressMs: Int64 = 400
    public static let noticeMs: Int64 = 2_000
    public static let rejectMs: Int64 = 1_500
    static let slopPoints = 10.0
    static let judgeLinePoints = 16.0
    static let minHitPoints = 48.0
    static let decodeLeadMs: Int64 = 8_000
    static let decodeTailMs: Int64 = 1_500
    static let waveformBuckets = 800
    static let trialPasses: Int64 = 4
    static let trialMinMs: Int64 = 8_000

    public let gameId: String
    public let title: String?
    public let artist: String?

    private let services: EditorServices
    private let hasBestRecord: Bool
    private let compensationMs: @MainActor (_ hasMusic: Bool) -> Int
    private let now: () -> Int64
    private let onTrial: @MainActor (PlayableSong, _ trialStartMs: Int64) -> Void
    private let onLeave: @MainActor () -> Void
    private let onReassign: @MainActor () -> Void

    private var songUri: String?
    private var songDurationMs: Int64?
    private var recordedTagTitle: String?
    private var chartRev: Int
    private var session: EditSession
    /// Goes up whenever `session` changed.
    @Published private var version = 0
    @Published private var preview: EditState?

    @Published public private(set) var pendingDraft: EditDraft?
    @Published public private(set) var checkingSong = false
    @Published public private(set) var songMismatch: EditorSongMismatch?

    @Published public var mode = EditMode.add
    @Published public var snap = SnapDivision.default
    @Published public private(set) var speed: Float = 1
    @Published public private(set) var panel = EditPanel.none
    @Published public private(set) var showExitDialog = false

    /// Fingers this device was tested for; nil when it was not.
    public var maxFingers: Int?

    /// Not published: read it, and `page`, from the frame loop.
    public private(set) var timeMs: Int64 = 0
    @Published public private(set) var playing = false
    @Published public private(set) var songState: SongState
    @Published public private(set) var waveform: [Float]?
    @Published public private(set) var notice: UiText?
    @Published public private(set) var reject: RejectMark?
    /// Not published: it moves with the finger.
    public private(set) var gesturePreview: Note?

    /// Height of the play area in points; touch tolerances depend on it.
    public var viewHeight = 360.0

    private var noticeUntil: Int64 = 0
    private(set) var pcm: DecodedPcm?
    private var player: any SongPlayer
    private var loadJob: Task<Void, Never>?
    private var extendJob: Task<Void, Never>?
    private var latencyMs = 0
    private var released = false

    init(
        game: StoredGame, services: EditorServices, draft: EditDraft?, hasBestRecord: Bool = false,
        compensationMs: @escaping @MainActor (_ hasMusic: Bool) -> Int = { _ in 0 },
        now: @escaping () -> Int64 = HostClock.now,
        onTrial: @escaping @MainActor (PlayableSong, _ trialStartMs: Int64) -> Void,
        onLeave: @escaping @MainActor () -> Void, onReassign: @escaping @MainActor () -> Void = {}
    ) {
        gameId = game.gameId
        title = game.title
        artist = game.artist
        self.services = services
        self.hasBestRecord = hasBestRecord
        self.compensationMs = compensationMs
        self.now = now
        self.onTrial = onTrial
        self.onLeave = onLeave
        self.onReassign = onReassign
        songUri = game.songUri
        songDurationMs = game.songDurationMs
        recordedTagTitle = game.songTagTitle
        chartRev = game.chartRev
        session = EditSession(EditState(game.chart, game.rangeStartMs, game.rangeEndMs))
        pendingDraft = draft.flatMap { $0.baseChartRev == game.chartRev ? $0 : nil }
        songState = game.songUri == nil ? .missing : .loading(progress: 0)
        player = services.audio.player(nil)
        whole = SongPreview(files: services.files, decoder: services.decoder, audio: services.audio)
        timeMs = clampToVisible(game.rangeStartMs)
        if songUri != nil { loadSong() }
        if pendingDraft != nil { checkSong() }
    }

    public func displayTitle() -> String {
        let name = title ?? StringKey.common_untitled.text()
        guard let artist = artist?.nilIfBlank else { return name }
        return "\(name) - \(artist)"
    }

    public var showDraftDialog: Bool { pendingDraft != nil && !checkingSong && songMismatch == nil }

    public var state: EditState { preview ?? session.state }
    public var canUndo: Bool { session.canUndo }
    public var canRedo: Bool { session.canRedo }
    public var isDirty: Bool { session.isDirty }
    public var canSave: Bool { session.canSave }
    public var difficultyDelta: Int { state.difficulty - session.openedDifficulty }
    public var hasMusic: Bool { songState != .missing }
    public var songDurationLimit: Int64? { songDurationMs }

    private var builder: GestureBuilder { GestureBuilder(state.chart, snap: snap) }

    // MARK: S16 before S33

    private func checkSong() {
        guard let songUri, let recorded = songDurationMs, songUri != DemoSongRef.uri else { return }
        checkingSong = true
        let tag = recordedTagTitle
        Task { [weak self, services] in
            let info = try? await SongInfoLoader(files: services.files, decoder: services.decoder).load(
                songUri, sourceKind: SongKind.document)
            guard let self, self.songUri == songUri else { return }
            if let info,
                let mismatch = SongMatch.check(
                    oldTitle: tag, oldDurationMs: recorded, newTagTitle: info.tagTitle, newDurationMs: info.durationMs)
            {
                self.songMismatch = EditorSongMismatch(
                    recordedTitle: tag, recordedDurationMs: recorded, foundTitle: info.tagTitle,
                    foundDurationMs: info.durationMs, mismatch: mismatch)
            }
            self.checkingSong = false
        }
    }

    public func keepMismatchedSong() { songMismatch = nil }

    // MARK: Playback and timeline

    private func visibleRange(_ state: EditState) -> ClosedRange<Int64> {
        PassPage.visibleRange(state.chart.sweep, rangeStartMs: state.rangeStartMs, rangeEndMs: state.rangeEndMs)
    }

    public var firstPassIndex: Int64 { visibleRange(state).lowerBound }

    public var page: PassPage {
        let state = state
        let range = visibleRange(state)
        let index = state.chart.sweep.passIndex(Double(timeMs))
        return PassPage(state.chart.sweep, min(max(index, range.lowerBound), range.upperBound))
    }

    private func clampToVisible(_ ms: Int64) -> Int64 {
        let state = state
        let range = visibleRange(state)
        let sweep = state.chart.sweep
        let low = max(state.rangeStartMs, sweep.passStartMs(range.lowerBound))
        let high = min(state.rangeEndMs, sweep.passStartMs(range.upperBound + 1)) - 1
        return min(max(ms, low), max(low, high))
    }

    private func clampToRange(_ ms: Int64) -> Int64 { min(max(ms, state.rangeStartMs), state.rangeEndMs - 1) }

    public func togglePlay() {
        if playing { pause() } else { play() }
    }

    public func play() {
        if case .loading = songState {
            show(UiText(.s8_notice_loading_play))
            return
        }
        if timeMs >= state.rangeEndMs { timeMs = clampToVisible(state.rangeStartMs) }
        refreshLatency()
        player.speed = speed
        startPlayer()
    }

    private func startPlayer() {
        let started = player.playFrom(timeMs * 1000)
        if playing != started { playing = started }
        if !started {
            player.pause()
            show(UiText(.s5_call_notice))
        }
    }

    public func pause() {
        guard playing else { return }
        timeMs = currentMs()
        player.pause()
        playing = false
    }

    public func seekTo(_ ms: Int64) {
        timeMs = clampToVisible(clampToRange(ms))
        if playing { startPlayer() }
        cancelGesture()
    }

    public func previousPass() { seekTo(page.startMs - state.chart.sweep.periodMs) }
    public func nextPass() { seekTo(page.endMs) }
    public func stepBack() { seekTo(builder.prevGrid(timeMs)) }
    public func stepForward() { seekTo(builder.nextGrid(timeMs)) }

    public func changeSpeed(_ value: Float) {
        speed = value
        guard playing else { return }
        timeMs = currentMs()
        player.speed = value
        startPlayer()
    }

    private func currentMs() -> Int64 { playing ? floorDiv(player.songTimeAt(now()), 1000) : timeMs }

    private func refreshLatency() { latencyMs = compensationMs(songState != .missing) }

    private func pressedMs() -> Int64 {
        guard playing else { return timeMs }
        let player = player
        let clock = AnySongClock { nanos in MainActor.assumeIsolated { player.songTimeAt(nanos) } }
        return floorDiv(EditLatency.songUsAt(clock, pressNanos: now(), compensationMs: latencyMs), 1000)
    }

    public func tick() {
        let now = now()
        if playing {
            let time = currentMs()
            timeMs = time
            let end = state.rangeEndMs
            if time >= end {
                player.pause()
                playing = false
                timeMs = end - 1
                finishGestureAtPlayEnd()
            }
        }
        gestureTick(now)
        if notice != nil, now >= noticeUntil { notice = nil }
        if let reject, now >= reject.untilNanos { self.reject = nil }
    }

    /// The output device changed or another app took the sound: stop playing.
    public func onAudioInterrupted() { pause() }

    private func show(_ text: UiText, millis: Int64 = noticeMs) {
        notice = text
        noticeUntil = now() + millis * 1_000_000
    }

    // MARK: Gestures

    private enum Gesture {
        case pending(x: Double, y: Double, downNanos: Int64, downMs: Int64)
        case holding(headMs: Int64, x: Double, pressedWhilePlaying: Bool, dragEndMs: Int64?)
        case lining(LineRecorder, pageEndMs: Int64, lastX: Double)
    }

    private var gesture: Gesture?
    private var downPage: PassPage?

    private var slop: Double { Self.slopPoints / viewHeight }
    private var judgeLineTolerance: Double { Self.judgeLinePoints / viewHeight }
    private var hitRadius: Double { max(Geometry.hitRadius, Self.minHitPoints / 2 / viewHeight) }

    public func touchDown(_ x: Double, _ y: Double) {
        if pendingDraft != nil || panel != .none || showExitDialog { return }
        if playing { refreshLatency() }
        gesture = .pending(x: x, y: y, downNanos: now(), downMs: pressedMs())
        downPage = page
    }

    public func touchMove(_ x: Double, _ y: Double) {
        switch gesture {
        case .pending(let downX, let downY, _, let downMs):
            guard Geometry.distance(downX, downY, x, y) > slop else { return }
            if mode == .add {
                startLine(downX, downY, downMs: downMs, x, y)
            } else {
                gesture = nil
            }
        case .holding(let headMs, let headX, let pressedWhilePlaying, _):
            guard !pressedWhilePlaying, let page = downPage else { return }
            let t = pageTime(page, y)
            let dragged = t > headMs && Geometry.distance(x, y, headX, page.yAtTime(headMs)) > slop
            let end = dragged ? t : nil
            gesture = .holding(headMs: headMs, x: headX, pressedWhilePlaying: false, dragEndMs: end)
            gesturePreview = .hold(builder.holdPaused(headMs, headX, end))
        case .lining(let recorder, let pageEndMs, _):
            gesture = .lining(recorder, pageEndMs: pageEndMs, lastX: x)
            if !playing, let page = downPage {
                recorder.update(pageTime(page, y), x)
                gesturePreview = previewOf(recorder)
            }
        case nil: break
        }
    }

    public func touchUp() {
        guard let ended = gesture else { return }
        cancelGesture()
        switch ended {
        case .pending(let x, let y, _, let downMs):
            if mode == .remove {
                removeAt(x, y)
            } else {
                commitAdd(.tap(builder.tap(headTime(y, downMs), x)))
            }
        case .holding(let headMs, let x, let pressedWhilePlaying, let dragEndMs):
            addHold(headMs, x, pressedWhilePlaying, dragEndMs)
        case .lining(let recorder, _, _): finishLine(recorder)
        }
    }

    public func cancelGesture() {
        gesture = nil
        gesturePreview = nil
    }

    private func gestureTick(_ now: Int64) {
        switch gesture {
        case .pending(let x, let y, let downNanos, let downMs):
            guard mode == .add, now - downNanos >= Self.longPressMs * 1_000_000 else { return }
            let head = builder.snapTime(headTime(y, downMs))
            gesture = .holding(headMs: head, x: x, pressedWhilePlaying: playing, dragEndMs: nil)
            gesturePreview = .hold(builder.holdPaused(head, x, nil))
        case .lining: if playing { updatePlayingLine() }
        default: break
        }
    }

    private func pageTime(_ page: PassPage, _ y: Double) -> Int64 { min(page.timeAtY(y), page.endMs - 1) }

    private func headTime(_ y: Double, _ downMs: Int64) -> Int64 {
        if playing { return downMs }
        let page = downPage ?? page
        let onJudgeLine = abs(y - page.yAtTime(timeMs)) <= judgeLineTolerance && page.contains(timeMs)
        return onJudgeLine ? timeMs : pageTime(page, y)
    }

    private func previewOf(_ recorder: LineRecorder) -> Note {
        if let line = recorder.preview() { return .line(line) }
        return .tap(builder.tap(recorder.head.0, recorder.head.1))
    }

    private func startLine(_ downX: Double, _ downY: Double, downMs: Int64, _ x: Double, _ y: Double) {
        let head = headTime(downY, downMs)
        let recorder = LineRecorder(builder, startT: head, startX: downX)
        let page = playing ? PassPage.at(state.chart.sweep, head) : downPage ?? page
        gesture = .lining(recorder, pageEndMs: page.endMs, lastX: x)
        if playing {
            updatePlayingLine()
        } else {
            recorder.update(pageTime(page, y), x)
            gesturePreview = previewOf(recorder)
        }
    }

    private func updatePlayingLine() {
        guard case .lining(var recorder, let pageEndMs, let lastX) = gesture else { return }
        let now = pressedMs()
        if now >= pageEndMs {
            finishLine(recorder, cutAtMs: pageEndMs)
            let next = PassPage.at(state.chart.sweep, pageEndMs)
            recorder = LineRecorder(builder, startT: next.startMs, startX: lastX)
            gesture = .lining(recorder, pageEndMs: next.endMs, lastX: lastX)
            downPage = next
        }
        recorder.update(now, lastX)
        gesturePreview = previewOf(recorder)
    }

    private func finishLine(_ recorder: LineRecorder, cutAtMs: Int64? = nil) {
        var note = recorder.finish()
        if let cutAtMs, case .line(var line) = note {
            line.points.removeAll { $0.t >= cutAtMs }
            note = line.points.isEmpty ? .tap(ChartEditing.manualTap(line.t, line.x)) : .line(line)
        }
        commitAdd(note)
    }

    private func finishGestureAtPlayEnd() {
        switch gesture {
        case .lining(let recorder, _, _):
            cancelGesture()
            finishLine(recorder)
        case .holding(let headMs, let x, let pressedWhilePlaying, let dragEndMs):
            cancelGesture()
            addHold(headMs, x, pressedWhilePlaying, dragEndMs)
        default: break
        }
    }

    private func addHold(_ headMs: Int64, _ x: Double, _ pressedWhilePlaying: Bool, _ dragEndMs: Int64?) {
        commitAdd(
            pressedWhilePlaying
                ? builder.holdPlaying(headMs, pressedMs(), x) : .hold(builder.holdPaused(headMs, x, dragEndMs)))
    }

    private func removeAt(_ x: Double, _ y: Double) {
        let page = downPage ?? page
        guard let hit = NoteHitTest.find(state.playable, page: page, x: x, y: y, hitRadius: hitRadius) else { return }
        commit(ChartEditing.remove(session.state, hit))
        reject = nil
    }

    private func commitAdd(_ note: Note) {
        switch ChartEditing.add(session.state, note, maxFingers: maxFingers) {
        case .added(let next, _, let exceedsFingers):
            commit(next)
            reject = nil
            if exceedsFingers { show(UiText(.s8_notice_fingers, .int(maxFingers ?? 0)), millis: 3_000) }
        case .rejected(let reason, let note, let blockers):
            reject = RejectMark(
                note: note, blockers: blockers, message: reason.text(), untilNanos: now() + Self.rejectMs * 1_000_000)
            show(reason.text())
        }
    }

    // MARK: Undo, save, leave

    private func commit(_ next: EditState) {
        session.commit(next)
        preview = nil
        version += 1
    }

    public func undo() {
        if session.undo() { afterHistoryMove() }
    }

    public func redo() {
        if session.redo() { afterHistoryMove() }
    }

    private func afterHistoryMove() {
        preview = nil
        reject = nil
        version += 1
        seekTo(timeMs)
    }

    @discardableResult
    public func save() -> Bool {
        guard session.canSave else {
            show(UiText(.s8_notice_need_note))
            return false
        }
        guard session.isDirty else {
            show(UiText(.s8_notice_nothing_to_save))
            return true
        }
        let current = session.state
        do {
            chartRev = try services.charts.save(
                ChartSave(
                    gameId: gameId, chart: current.chart, rangeStartMs: current.rangeStartMs,
                    rangeEndMs: current.rangeEndMs, difficulty: current.difficulty, counts: current.counts,
                    maxSimultaneous: ChartStats.maxSimultaneous(current.playable)))
        } catch {
            show(UiText(.s12_save_failed, .string(error.localizedDescription)), millis: 3_000)
            return false
        }
        session.markSaved()
        version += 1
        show(
            hasBestRecord
                ? UiText(.s8_notice_saved_best, .text(UiText(.common_chart_changed))) : UiText(.s8_notice_saved),
            millis: 3_000)
        return true
    }

    public func requestExit() {
        if panel != .none {
            closePanel()
        } else if isDirty {
            pause()
            showExitDialog = true
        } else {
            leave()
        }
    }

    public func dismissExitDialog() { showExitDialog = false }

    public func discardAndLeave() {
        try? services.drafts.delete(gameId)
        leave()
    }

    public func saveAndLeave() {
        if save() { leave() }
    }

    private func leave() {
        showExitDialog = false
        release()
        onLeave()
    }

    /// The app left the foreground: stop, and keep unsaved edits as a draft.
    public func onHostStopped() {
        pause()
        cancelGesture()
        guard session.isDirty, !released else { return }
        let current = session.state
        try? services.drafts.save(
            EditDraft(
                gameId: gameId, baseChartRev: chartRev, rangeStartMs: current.rangeStartMs,
                rangeEndMs: current.rangeEndMs, chart: current.chart, savedAtMs: currentTimeMillis()))
    }

    public func resumeDraft() {
        guard let draft = pendingDraft else { return }
        session = EditSession(
            EditState(draft.chart, draft.rangeStartMs, draft.rangeEndMs), startDirty: true,
            baseDifficulty: session.openedDifficulty)
        pendingDraft = nil
        version += 1
        timeMs = clampToVisible(draft.rangeStartMs)
        reloadAudioIfNeeded()
    }

    public func discardDraft() {
        try? services.drafts.delete(gameId)
        pendingDraft = nil
    }

    func release() {
        guard !released else { return }
        released = true
        loadJob?.cancel()
        extendJob?.cancel()
        whole.release()
        player.release()
        player = services.audio.player(nil)
        pcm = nil
    }

    // MARK: S30 whole song density

    @Published public private(set) var densityMaxedOut = false
    @Published public private(set) var densityBeforeAuto = 0
    @Published public private(set) var densityBeforeDifficulty = 0

    public func openDensity() {
        pause()
        densityBeforeAuto = session.state.autoCount
        densityBeforeDifficulty = session.state.difficulty
        densityMaxedOut = false
        panel = .density
    }

    public func densityChanged(_ value: Double) {
        let result = ChartEditing.applyDensity(session.state, value)
        preview = result.state
        densityMaxedOut = result.maxedOut
        reject = nil
    }

    public func densityReleased() {
        guard let changed = preview else { return }
        preview = nil
        let old = session.state.chart
        if changed.chart.density.value != old.density.value || changed.chart.notes != old.notes { commit(changed) }
    }

    public func densityReset() {
        densityChanged(1)
        densityReleased()
    }

    public func closePanel() {
        densityReleased()
        extendJob?.cancel()
        whole.release()
        extendProgress = nil
        panel = .none
    }

    // MARK: S31 range

    /// Waveform and listen buttons of the range panel.
    public let whole: SongPreview

    @Published public var draftStartMs: Int64 = 0
    @Published public var draftEndMs: Int64 = 0
    @Published public private(set) var extendProgress: ExtendProgress?
    @Published public private(set) var rangeMessage: UiText?

    public func togglePreview(_ which: RangePreview) {
        whole.toggle(which, startMs: draftStartMs, endMs: draftEndMs)
    }

    public func stopPreview() { whole.stop() }

    public func openRange() {
        pause()
        draftStartMs = state.rangeStartMs
        draftEndMs = state.rangeEndMs
        rangeMessage = nil
        whole.release()
        if songState != .missing, let songUri, let songDurationMs { whole.read(songUri, durationMs: songDurationMs) }
        panel = .range
    }

    public var rangePlan: RangePlan {
        let state = state
        return RangeRules.plan(
            state.chart, oldStartMs: state.rangeStartMs, oldEndMs: state.rangeEndMs, newStartMs: draftStartMs,
            newEndMs: draftEndMs, hasMusic: songState != .missing, songDurationMs: songDurationMs)
    }

    public func applyRange() {
        let old = session.state
        let start = draftStartMs
        let end = draftEndMs
        switch rangePlan {
        case .invalid, .unchanged, .noMusic: return
        case .immediate: finishRange(ChartEditing.withRange(old, startMs: start, endMs: end))
        case .needAnalysis(let missing, _, _):
            guard let songUri else { return }
            extendProgress = ExtendProgress(segment: 0, total: missing.count, fraction: 0)
            rangeMessage = nil
            let chart = old.chart
            let token = services.background.begin("extend")
            extendJob = Task { [weak self, services] in
                defer { services.background.end(token) }
                do {
                    let extended = try await services.generator.extend(
                        chart, songUri: songUri, missing: missing, newStartMs: start, newEndMs: end
                    ) { [weak self] segment, total, fraction in
                        Task { @MainActor [weak self] in
                            guard let self, self.extendProgress != nil else { return }
                            self.extendProgress = ExtendProgress(segment: segment, total: total, fraction: fraction)
                        }
                    }
                    guard let self, !Task.isCancelled else { return }
                    self.extendProgress = nil
                    self.finishRange(EditState(extended, start, end))
                } catch {
                    guard let self, !Task.isCancelled, !(error is CancellationError) else { return }
                    self.extendProgress = nil
                    self.rangeMessage = Self.extendFailure(error)
                }
            }
        }
    }

    private static func extendFailure(_ error: any Error) -> UiText {
        switch error {
        case is NoRhythmException: UiText(.s31_fail_no_rhythm)
        case is SongUnavailableException: UiText(.s31_fail_unavailable)
        default: UiText(.s31_fail_other, .string(String(describing: type(of: error))))
        }
    }

    private func finishRange(_ next: EditState) {
        let old = session.state
        commit(next)
        whole.release()
        panel = .none
        if next.rangeStartMs < old.rangeStartMs {
            timeMs = next.rangeStartMs
        } else if next.rangeEndMs > old.rangeEndMs {
            timeMs = old.rangeEndMs
        }
        timeMs = clampToVisible(clampToRange(timeMs))
        reloadAudioIfNeeded()
    }

    public func requestReassign() {
        pause()
        onReassign()
    }

    /// `offsetMs` is how much later every moment comes in the new file; the saved level has moved already.
    func onSongReassigned(_ uri: String, tagTitle: String?, durationMs: Int64, offsetMs: Int64 = 0) {
        if offsetMs != 0 {
            session.shift(byMs: offsetMs)
            if let draft = pendingDraft {
                pendingDraft = EditState(draft.chart, draft.rangeStartMs, draft.rangeEndMs).shifted(byMs: offsetMs).map {
                    EditDraft(
                        gameId: draft.gameId, baseChartRev: draft.baseChartRev, rangeStartMs: $0.rangeStartMs,
                        rangeEndMs: $0.rangeEndMs, chart: $0.chart, savedAtMs: draft.savedAtMs)
                }
            }
            preview = nil
            version += 1
            timeMs = clampToVisible(clampToRange(timeMs + offsetMs))
        }
        songUri = uri
        songDurationMs = durationMs
        recordedTagTitle = tagTitle
        songMismatch = nil
        checkingSong = false
        whole.release()
        pcm = nil
        loadSong()
    }

    // MARK: Song and waveform

    private func reloadAudioIfNeeded() {
        guard let pcm else { return }
        let state = state
        if state.rangeStartMs * 1000 >= pcm.startUs && state.rangeEndMs * 1000 <= pcm.endUs { return }
        loadSong()
    }

    private func loadSong() {
        loadJob?.cancel()
        guard let songUri else {
            songState = .missing
            return
        }
        songState = .loading(progress: 0)
        let state = state
        let startUs = max(0, state.rangeStartMs - Self.decodeLeadMs) * 1000
        let endUs = (state.rangeEndMs + Self.decodeTailMs) * 1000
        loadJob = Task { [weak self, services] in
            do {
                guard let url = services.files.url(songUri) else {
                    throw SongUnavailableException("no file for \(songUri)")
                }
                let decoded = try await services.decoder.decode(url, startUs: startUs, endUs: endUs) { [weak self] value in
                    Task { @MainActor [weak self] in
                        guard let self, case .loading = self.songState else { return }
                        self.songState = .loading(progress: value)
                    }
                }
                guard let self, !Task.isCancelled else { return }
                self.installPcm(decoded)
            } catch {
                guard let self, !Task.isCancelled else { return }
                self.songState = .missing
            }
        }
    }

    private func installPcm(_ decoded: DecodedPcm) {
        let wasPlaying = playing
        if wasPlaying { pause() }
        player.release()
        pcm = decoded
        player = services.audio.player(decoded)
        songState = .ready
        computeWaveform(decoded)
        if wasPlaying { play() }
    }

    private func computeWaveform(_ decoded: DecodedPcm) {
        let state = session.state
        let (start, end) = (state.rangeStartMs, state.rangeEndMs)
        Task { [weak self] in
            self?.waveform = await SongPreview.peaks(decoded, start, end, Self.waveformBuckets)
        }
    }

    // MARK: Trial

    public func requestTrial() {
        if case .loading = songState {
            show(UiText(.s8_notice_loading_trial))
            return
        }
        pause()
        let state = state
        let start = clampToRange(page.startMs)
        let end = min(
            state.rangeEndMs, start + max(Self.trialPasses * state.chart.sweep.periodMs, Self.trialMinMs))
        let notes = state.chart.playableNotes(rangeStartMs: start, rangeEndMs: end)
        if notes.isEmpty {
            show(UiText(.s8_notice_trial_empty))
            return
        }
        onTrial(
            PlayableSong(
                title: title, artist: artist, pcm: pcm, chart: state.chart, rangeStartMs: start, rangeEndMs: end,
                difficulty: Difficulty.of(notes, rangeStartMs: start, rangeEndMs: end)),
            start)
    }

    func onTrialFinished(_ startMs: Int64) { timeMs = clampToVisible(clampToRange(startMs)) }
}
