import CoreGraphics
import Foundation
import Combine
import RubatoCore
import RubatoEditing
import RubatoGenerator
import RubatoRender

public enum Screen: Sendable {
    case games
    case songPick
    case importLevel
    case range
    case generate
    case prepare
    case howTo
    case calibrate
    case touchTest
    case play
    case result
    case appSettings
    case edit
    case records
}

public enum GenerationUi: Sendable {
    case idle
    case running(stage: GenerationStage, progress: Float)
    case done(Generated)
    /// `retryRange`: choosing another range helps more than another song.
    case failed(message: UiText, retryRange: Bool)
}

/// S7. `best` is what the stored record became; nil when it could not be saved.
public struct ResultUi: Sendable {
    public let song: PlayableSong
    public let summary: ScoreSummary
    public let gameId: String?
    public let songUri: String?
    public let best: BestUpdate?
}

/// S16: answer with `AppModel.confirmMismatch()` or `cancelMismatch()`.
@MainActor
public struct SongMismatchPrompt {
    public let old: SongLabel
    public let info: SongInfo
    public let mismatch: SongMismatch
    let use: () -> Void
    let discard: () -> Void
}

/// The state of the app: the list, creating, importing, preparing, playing, editing, settings and backup.
@MainActor
public final class AppModel: ObservableObject {
    /// A new game starts with the first minute and a half.
    public static let defaultLengthMs: Int64 = 90_000
    public static let minLengthMs: Int64 = 10_000
    public static let maxLengthMs: Int64 = 300_000
    nonisolated static let coverMaxEdge = 320

    public let games: GameRepository
    public let device: DeviceStore
    public let settingsState: SettingsState
    public let resources: AppResources
    public let licenses: LicenseCatalog
    public let backup: BackupModel
    public let background: BackgroundModel

    private let env: AppEnvironment
    private let db: RubatoDb
    private let bestRecords: BestRecordRepository
    private let playRecords: PlayRecordRepository
    private let chartStore: DbChartStore
    private let draftStore: DbEditDraftStore
    private let gameSettings: DbGameSettingsStore
    private let prefs: LibraryPrefs
    private let files: SongFiles
    private let generator: any ChartGenerating
    private let levels: LevelTransfer
    private let listener: SongListener

    @Published public private(set) var screen = Screen.games {
        didSet { screenChanged(from: oldValue) }
    }

    @Published public private(set) var theme: ThemeColors

    // MARK: S1

    @Published public private(set) var list: [GameListItem] = []
    @Published public private(set) var listLoaded = false
    @Published public private(set) var listError = false
    @Published public private(set) var missingIds: Set<String> = []
    @Published public var selectedId: String?
    @Published public private(set) var sort: ListSort
    @Published public private(set) var message: Notice?
    @Published public private(set) var loadingSong = false

    // MARK: S2 to S4

    @Published public private(set) var pickMode = PickMode.newGame
    /// Set while S2 is open.
    @Published public private(set) var songPick: SongPickModel?
    @Published public private(set) var song: SongInfo?
    @Published public var rangeStartMs: Int64 = 0
    @Published public var rangeLengthMs = AppModel.defaultLengthMs
    /// Waveform and listen buttons of S3; set while S3 is open.
    @Published public private(set) var songPreview: SongPreview?
    @Published public private(set) var generation = GenerationUi.idle
    @Published public private(set) var createdGameId: String?
    @Published public private(set) var mismatchPrompt: SongMismatchPrompt?

    // MARK: S5 to S8, S12, S14

    @Published public private(set) var prepare: PrepareState?
    @Published public private(set) var play: PlayController?
    @Published public private(set) var result: ResultUi?
    @Published public private(set) var editor: EditorController?
    @Published public private(set) var sharing: GameListItem?
    @Published public private(set) var importDraft: ImportDraft?
    /// Set while S18 is open.
    @Published public private(set) var records: RecordsModel?

    private var pickReturn = Screen.games
    private var generationJob: Task<Void, Never>?
    private var generationRun = 0
    private var listJob: Task<Void, Never>?
    private var startJob: Task<Void, Never>?
    private var trialFromEditor: Int64?
    private var restoringDemo = false
    private weak var calibration: CalibrationModel?

    public init(_ env: AppEnvironment) throws {
        self.env = env
        db = try RubatoDb.openOrReset(
            env.directory.appendingPathComponent(RubatoDb.fileName), nowMs: env.nowMs())
        let games = GameRepository(db)
        self.games = games
        bestRecords = BestRecordRepository(db, games)
        playRecords = PlayRecordRepository(db)
        chartStore = DbChartStore(db, games)
        draftStore = DbEditDraftStore(db)
        gameSettings = DbGameSettingsStore(db)
        device = DeviceStore(env.defaults, model: env.deviceModel)
        prefs = LibraryPrefs(env.defaults)
        sort = prefs.sort
        resources = env.resources
        licenses = LicenseCatalog(env.resources)
        files = SongFiles(root: env.directory, resources: env.resources, library: env.library)
        listener = SongListener(files: files, decoder: env.decoder)
        generator = env.generator ?? GenerationPipeline(files: files, decoder: env.decoder)
        levels = LevelTransfer(games: games, appVersion: env.appVersion, directory: env.temporaryDirectory)
        settingsState = SettingsState(
            games: gameSettings, device: device, audio: env.audio, vibration: env.vibration, localizer: env.localizer,
            maxRefreshRate: env.maxRefreshRate)
        theme = settingsState.theme.colors
        background = BackgroundModel(settings: settingsState, store: BackgroundStore(db))
        let manager = BackupManager(db: db, files: files, appVersion: env.appVersion, directory: env.temporaryDirectory)
        backup = BackupModel(
            manager: manager, games: games, device: device,
            auto: env.cloud.map { [games, device] in
                AutoBackup(cloud: $0, manager: manager, games: games, device: device, deviceName: env.deviceName, nowMs: env.nowMs)
            }, nowMs: env.nowMs)
        backup.onRestored = { [weak self] in await self?.restored(gameCount: $0) }
        settingsState.onThemeChanged = { [weak self] in self?.theme = $0.colors }
        settingsState.onSpeedChanged = { [weak self] in self?.reload() }
        env.audio.watchInterruptions { [weak self] _ in self?.audioInterrupted() }
        startJob = Task { [weak self] in await self?.start() }
    }

    #if os(iOS)
        public static func live() throws -> AppModel { try AppModel(.live()) }
    #endif

    private func start() async {
        try? await offMain { [games, prefs, resources, files, now = env.nowMs()] in
            try? Self.seedDemoSong(games, prefs, resources, nowMs: now)
            files.removeUnused(keep: try games.songUris())
        }
        db.onChange { [weak self] in
            Task { @MainActor in await self?.loadList() }
        }
        await loadList()
    }

    /// The demo song goes into the list on the first launch only; once deleted it stays away.
    nonisolated private static func seedDemoSong(
        _ games: GameRepository, _ prefs: LibraryPrefs, _ resources: AppResources, nowMs: Int64
    ) throws {
        if prefs.demoSeeded { return }
        try addDemoSong(games, resources, nowMs: nowMs)
        prefs.demoSeeded = true
    }

    @discardableResult
    nonisolated private static func addDemoSong(
        _ games: GameRepository, _ resources: AppResources, nowMs: Int64
    ) throws -> String {
        try games.create(
            DemoSong.ref, rangeStartMs: DemoSong.rangeStartMs, rangeEndMs: DemoSong.rangeEndMs,
            chart: DemoSong.loadChart(resources), nowMs: nowMs)
    }

    public var appVersion: String { env.appVersion }

    /// The artwork of a song, at most 320 pixels wide; nil when it has none.
    public func cover(_ songUri: String?) async -> CGImage? {
        guard let songUri else { return nil }
        if case .library = SongSources.decode(songUri) {
            return try? await offMain { [files] in files.libraryCover(songUri, maxEdge: Self.coverMaxEdge) }
        }
        guard let url = files.url(songUri) else { return nil }
        return await env.decoder.cover(url, maxEdge: Self.coverMaxEdge)
    }

    // MARK: List

    public func reload() {
        Task { await loadList() }
    }

    public func dismissMessage(_ shown: Notice) {
        if message === shown { message = nil }
    }

    func loadList() async {
        let previous = listJob
        let job = Task {
            await previous?.value
            await readList()
        }
        listJob = job
        await job.value
    }

    private func readList() async {
        do {
            let (items, missing) = try await offMain { [games, files] in
                let all = try games.list()
                return (all, Set(all.filter { !files.isReadable($0.song?.uri) }.map(\.id)))
            }
            list = items.sorted(by: sort)
            missingIds = missing
            listError = false
            if !list.contains(where: { $0.id == selectedId }) { selectedId = list.first?.id }
        } catch {
            listError = true
        }
        listLoaded = true
    }

    public func chooseSort(_ value: ListSort) {
        sort = value
        prefs.sort = value
        list = list.sorted(by: value)
        selectedId = list.first?.id
    }

    /// The line speed of one game; nil goes back to the speed of the settings.
    public func setSpeed(_ id: String, _ speed: PlaySpeed?) {
        Task {
            try? await offMain { [games] in try games.setSpeed(id, speed) }
        }
    }

    public func deleteGame(_ id: String) {
        Task {
            try? await offMain { [games, prefs, files] in
                let uri = try games.delete(id)
                prefs.forgetWarned(id)
                if let uri, try games.usageOf(uri) == 0 { files.release(uri) }
            }
        }
    }

    public var canRestoreDemo: Bool { listLoaded && !listError && !list.contains(where: \.isDemo) }

    /// Puts the demo song back in the list after it was deleted, and selects it.
    public func restoreDemoSong() {
        guard canRestoreDemo, !restoringDemo else { return }
        restoringDemo = true
        Task {
            do {
                let id = try await offMain { [games, resources, now = env.nowMs()] in
                    try Self.addDemoSong(games, resources, nowMs: now)
                }
                await loadList()
                selectedId = id
                message = Notice(UiText(.s9_demo_restored), problem: false)
            } catch {
                message = Notice(UiText(.s9_demo_failed), problem: true)
            }
            restoringDemo = false
        }
    }

    // MARK: Navigation

    public func go(_ target: Screen) {
        message = nil
        if target == .games {
            if screen == .range || screen == .generate { discardPickedSong() }
            generation = .idle
            createdGameId = nil
            prepare?.job?.cancel()
            prepare = nil
        }
        screen = target
    }

    private func screenChanged(from old: Screen) {
        if screen != .range {
            songPreview?.release()
            songPreview = nil
        } else if songPreview == nil, let song {
            let preview = SongPreview(files: files, decoder: env.decoder, audio: env.audio)
            songPreview = preview
            preview.read(song.uri, durationMs: song.durationMs)
        }
        if screen != .songPick { songPick = nil }
        if screen != .records { records = nil }
        if screen == .games { background.reset() }
    }

    // MARK: Picking a song (S2)

    public func openSongPicker(_ mode: PickMode) {
        pickMode = mode
        if case .importFind = mode {
            pickReturn = .importLevel
        } else {
            pickReturn = screen == .prepare || screen == .edit ? screen : .games
        }
        message = nil
        songPick = SongPickModel(
            library: env.library, hint: mode.hint,
            createdUris: { [weak self] in Set(self?.list.compactMap { $0.song?.uri } ?? []) },
            onAccessChanged: { [weak self] in self?.reload() })
        screen = .songPick
    }

    public func openReassignPicker(_ gameId: String) {
        guard let game = list.first(where: { $0.id == gameId }) else { return }
        openSongPicker(.reassign(gameId: gameId, label: game.label))
    }

    public func closeSongPicker() {
        message = nil
        screen = pickReturn
    }

    /// A song of the music library was chosen on S2.
    public func onSongPicked(_ song: DeviceSong) {
        pick { [files, env] in
            try await SongInfoLoader(files: files, decoder: env.decoder).load(
                song.uri, sourceKind: SongKind.mediaStore, fileName: song.fileName)
        }
    }

    /// A file was chosen in the system's file browser; nil when it was cancelled.
    public func onSongFilePicked(_ url: URL?) {
        guard let url else { return }
        pick { [files, env] in
            let uri = try await offMain { try files.importFile(url) }
            do {
                return try await SongInfoLoader(files: files, decoder: env.decoder).load(
                    uri, sourceKind: SongKind.document, fileName: url.lastPathComponent)
            } catch {
                await self.releaseUnused(uri)
                throw error
            }
        }
    }

    private func pick(_ load: @escaping @MainActor () async throws -> SongInfo) {
        guard !loadingSong else { return }
        let mode = pickMode
        message = nil
        loadingSong = true
        Task {
            defer { loadingSong = false }
            do {
                let info = try await load()
                switch mode {
                case .newGame:
                    if info.durationMs < Self.minLengthMs {
                        message = Notice(UiText(.s1_msg_too_short), problem: true)
                        await releaseUnused(info.uri)
                        return
                    }
                    song = info
                    rangeStartMs = 0
                    rangeLengthMs = min(Self.defaultLengthMs, info.durationMs)
                    screen = .range
                case .reassign(let gameId, let label): await onReassignPicked(gameId, label, info)
                case .importFind(let label): await onImportSongPicked(label, info)
                }
            } catch is UnsupportedSongException {
                message = Notice(UiText(.s1_msg_unsupported), problem: true)
            } catch is ProtectedSongException {
                message = Notice(UiText(.s1_msg_protected), problem: true)
            } catch {
                message = Notice(UiText(.s1_msg_unreadable), problem: true)
            }
        }
    }

    private func releaseUnused(_ songUri: String) async {
        try? await offMain { [games, files] in
            if try games.usageOf(songUri) == 0 { files.release(songUri) }
        }
    }

    private func discardPickedSong() {
        guard let picked = song else { return }
        song = nil
        if createdGameId != nil { return }
        Task { await releaseUnused(picked.uri) }
    }

    // MARK: Song mismatch (S16), reassigning

    private func onReassignPicked(_ gameId: String, _ label: SongLabel, _ info: SongInfo) async {
        let print = await songPrint(gameId)
        let row = try? await offMain { [games] in try games.row(gameId) }
        let verdict = await compare(info.ref, with: print, label, level: try? row?.level())
        guard let mismatch = verdict.mismatch else {
            await applyReassign(gameId, info, offsetMs: verdict.offsetMs)
            return
        }
        mismatchPrompt = SongMismatchPrompt(
            old: label, info: info, mismatch: mismatch,
            use: { [weak self] in Task { await self?.applyReassign(gameId, info) } },
            discard: { [weak self] in Task { await self?.releaseUnused(info.uri) } })
    }

    private func compare(
        _ song: SongRef, with print: SongPrint?, _ label: SongLabel, level: EditState?
    ) async -> SongVerdict {
        let metadata = SongMatch.check(
            oldTitle: label.title, oldDurationMs: label.durationMs, newTagTitle: song.title,
            newDurationMs: song.durationMs)
        var heard: SongPrint.Match?
        if let print { heard = await listener.compare(print, with: song.uri, durationMs: song.durationMs) }
        let verdict = SongVerdict.of(metadata: metadata, heard: heard)
        if verdict.offsetMs != 0, level?.shifted(byMs: verdict.offsetMs) == nil {
            return .differs(metadata ?? SongMismatch(titleDiffers: false, durationDiffers: false, soundDiffers: true))
        }
        return verdict
    }

    /// What the song of a game sounds like. Games from before prints existed get theirs from the song, if it is still there.
    private func songPrint(_ gameId: String) async -> SongPrint? {
        guard let row = try? await offMain({ [games] in try games.row(gameId) }) else { return nil }
        if let known = row.songPrint.flatMap(SongPrint.init(text:)) { return known }
        guard let uri = row.songUri,
            let made = await listener.print(uri, startMs: row.rangeStartMs, endMs: row.rangeEndMs)
        else { return nil }
        try? await offMain { [games] in try games.setSongPrint(gameId, made) }
        return made
    }

    public func confirmMismatch() {
        guard let prompt = mismatchPrompt else { return }
        mismatchPrompt = nil
        prompt.use()
    }

    /// Stays on S2 to choose another song.
    public func cancelMismatch() {
        guard let prompt = mismatchPrompt else { return }
        mismatchPrompt = nil
        prompt.discard()
    }

    private func applyReassign(_ gameId: String, _ info: SongInfo, offsetMs: Int64 = 0) async {
        let ref = info.ref
        do {
            let outcome = try await offMain { [games, files] in
                let outcome = try games.reassignSong(gameId, ref, offsetMs: offsetMs)
                if let old = outcome.oldUri, old != ref.uri, try games.usageOf(old) == 0 { files.release(old) }
                return outcome
            }
            await loadList()
            message = Notice(Self.reassigned(outcome, aligned: offsetMs != 0), problem: false)
        } catch {
            message = Notice(UiText(.s1_msg_unreadable), problem: true)
            return
        }
        switch pickReturn {
        case .prepare: openPrepare(gameId)
        case .edit:
            if let editor, editor.gameId == gameId {
                editor.onSongReassigned(ref.uri, tagTitle: ref.title, durationMs: ref.durationMs, offsetMs: offsetMs)
            }
            screen = .edit
        default: screen = .games
        }
    }

    private static func reassigned(_ outcome: Reassigned, aligned: Bool) -> UiText {
        if outcome.others > 0 {
            return UiText(aligned ? .s1_msg_reassigned_others_aligned : .s1_msg_reassigned_others, .int(outcome.others))
        }
        return UiText(aligned ? .s1_msg_reassigned_aligned : .s1_msg_reassigned)
    }

    // MARK: Sharing (S12)

    public func openShare(_ gameId: String) { sharing = list.first { $0.id == gameId } }

    public func closeShare() { sharing = nil }

    /// The level as a file for the system's share sheet.
    public func shareURL(_ gameId: String) async -> URL? {
        guard let level = await levelFile(gameId) else { return nil }
        do {
            return try await offMain { [levels] in try levels.writeShared(level) }
        } catch {
            levelSaved(error)
            return nil
        }
    }

    /// The level for the system's save sheet. Report back with `levelSaved(_:)`.
    public func levelFile(_ gameId: String) async -> BuiltLevel? {
        _ = await songPrint(gameId)
        do {
            return try await offMain { [levels, now = env.nowMs()] in try levels.build(gameId, nowMs: now) }
        } catch {
            levelSaved(error)
            return nil
        }
    }

    /// The save sheet closed: saved, or failed with an error. Nothing to report when it was cancelled.
    public func levelSaved(_ error: (any Error)? = nil) {
        sharing = nil
        message =
            error.map { Notice(UiText(.s12_save_failed, .string($0.localizedDescription)), problem: true) }
            ?? Notice(UiText(.s12_saved), problem: false)
    }

    // MARK: Importing (S12)

    /// A level file was picked on S1 or opened from another app.
    public func onLevelFilePicked(_ url: URL?) {
        guard let url else { return }
        Task {
            defer { levels.discardInboxCopy(url) }
            await startJob?.value
            if [.play, .edit, .generate, .calibrate, .touchTest].contains(screen) { return }
            do {
                let level = try await offMain { [levels] in try levels.read(url) }
                let draft = ImportDraft(level: level)
                if let same = list.first(where: { game in
                    guard let song = game.song, !missingIds.contains(game.id) else { return false }
                    return Self.sameSong(level.song, song)
                }) {
                    draft.song = same.song
                    draft.sameSongTitle = same.title
                }
                importDraft = draft
                message = nil
                screen = .importLevel
                if let song = draft.song { await listen(to: song, for: draft) }
            } catch {
                let tooNew = (error as? LevelFileException)?.problem == .tooNew
                message = Notice(UiText(tooNew ? .s12_err_too_new : .s12_err_not_level), problem: true)
                if screen != .games { screen = .games }
            }
        }
    }

    private static func sameSong(_ level: LevelSong, _ mine: SongRef) -> Bool {
        guard let a = level.title?.trimmingCharacters(in: .whitespacesAndNewlines),
            let b = mine.title?.trimmingCharacters(in: .whitespacesAndNewlines)
        else { return false }
        return a.equalsIgnoringCase(b) && abs(level.durationMs - mine.durationMs) <= SongMatch.durationToleranceMs
    }

    private func listen(to song: SongRef, for draft: ImportDraft) async {
        draft.verdict = nil
        draft.listening = true
        let verdict = await compare(song, with: draft.level.song.print, draft.label, level: draft.state)
        guard draft.song == song else { return }
        draft.verdict = verdict
        draft.listening = false
    }

    public func openImportSongPicker() {
        guard let draft = importDraft else { return }
        openSongPicker(.importFind(label: draft.label))
    }

    private func onImportSongPicked(_ label: SongLabel, _ info: SongInfo) async {
        guard let draft = importDraft else { return }
        let ref = info.ref
        let verdict = await compare(ref, with: draft.level.song.print, label, level: draft.state)
        let use = { [weak self] in
            guard let self else { return }
            let previous = draft.song
            draft.song = ref
            draft.verdict = verdict
            draft.listening = false
            draft.sameSongTitle = nil
            self.screen = .importLevel
            if let previous, previous.uri != ref.uri { Task { await self.releaseUnused(previous.uri) } }
        }
        guard let mismatch = verdict.mismatch else {
            use()
            return
        }
        mismatchPrompt = SongMismatchPrompt(
            old: label, info: info, mismatch: mismatch, use: use,
            discard: { [weak self] in Task { await self?.releaseUnused(info.uri) } })
    }

    /// Always adds a game, with the chosen song or without one.
    public func confirmImport(withSong: Bool) {
        guard let draft = importDraft, !draft.busy, draft.createdId == nil else { return }
        if withSong, draft.song == nil || draft.listening { return }
        let chosen = withSong ? draft.song : nil
        let level = draft.shifted(byMs: withSong ? draft.verdict?.offsetMs ?? 0 : 0)
        let label = draft.label
        draft.busy = true
        Task {
            defer { draft.busy = false }
            do {
                let id = try await offMain { [games, now = env.nowMs()] in
                    try games.create(
                        chosen, rangeStartMs: level.rangeStartMs, rangeEndMs: level.rangeEndMs, chart: level.chart,
                        nowMs: now, label: label, print: level.song.print)
                }
                await loadList()
                selectedId = id
                draft.createdId = id
                message = Notice(UiText(.s12_imported), problem: false)
            } catch {
                message = Notice(UiText(.s12_err_import_failed), problem: true)
            }
        }
    }

    public func importedPlay(_ gameId: String) {
        importDraft = nil
        openPrepare(gameId)
    }

    public func closeImport() {
        let draft = importDraft
        importDraft = nil
        if let draft, draft.createdId == nil, let picked = draft.song { Task { await releaseUnused(picked.uri) } }
        go(.games)
    }

    // MARK: Creating (S3, S4)

    public func startGenerate() {
        guard let info = song else { return }
        generationJob?.cancel()
        generation = .running(stage: .decode, progress: 0)
        screen = .generate
        let start = rangeStartMs
        let end = rangeStartMs + rangeLengthMs
        let token = env.background.begin("generate")
        generationRun += 1
        let onProgress: GenerationProgress = { [weak self, run = generationRun] stage, progress in
            Task { @MainActor in
                if self?.generationRun == run { self?.showProgress(stage, progress) }
            }
        }
        generationJob = Task {
            defer { env.background.end(token) }
            do {
                let generated = try await generator.run(info, startMs: start, endMs: end, onProgress: onProgress)
                try Task.checkCancellation()
                let ref = info.ref
                let id = try await offMain { [games, now = env.nowMs()] in
                    try games.create(ref, rangeStartMs: start, rangeEndMs: end, chart: generated.song.chart, nowMs: now,
                        print: generated.print)
                }
                if Task.isCancelled { return }
                createdGameId = id
                generation = .done(generated)
            } catch {
                if Task.isCancelled || error is CancellationError { return }
                generation = Self.failure(error)
            }
        }
    }

    private func showProgress(_ stage: GenerationStage, _ progress: Float) {
        guard case .running(let shown, let value) = generation else { return }
        if stage.rawValue > shown.rawValue || (stage == shown && progress > value) {
            generation = .running(stage: stage, progress: progress)
        }
    }

    private static func failure(_ error: any Error) -> GenerationUi {
        switch error {
        case is SongUnavailableException: .failed(message: UiText(.s4_fail_unavailable), retryRange: false)
        case is AudioDecodeException: .failed(message: UiText(.s4_fail_decode), retryRange: false)
        case is NoRhythmException: .failed(message: UiText(.s4_fail_no_rhythm), retryRange: true)
        default:
            .failed(
                message: UiText(.s4_fail_other, .string(String(describing: type(of: error)))), retryRange: true)
        }
    }

    /// Back to S3 with the same range.
    public func cancelGenerate() {
        generationJob?.cancel()
        generationJob = nil
        generation = .idle
        screen = .range
    }

    // MARK: Preparing (S14)

    /// Decodes the song every time, then checks. Without anything to ask it goes straight to S5.
    public func openPrepare(_ gameId: String) {
        guard let game = list.first(where: { $0.id == gameId }) else { return }
        prepare?.job?.cancel()
        let state = PrepareState(game: game)
        prepare = state
        screen = .prepare
        state.job = Task {
            do {
                let (stored, chart, best, printed) = try await offMain { [games, bestRecords] in
                    guard let stored = try games.chart(gameId) else { throw GameMissingError(id: gameId) }
                    let chart = SpeedLayout.apply(
                        try ChartJson.decode(stored.chartJson), speed: game.speed, rangeStartMs: game.rangeStartMs,
                        rangeEndMs: game.rangeEndMs)
                    return (stored, chart, try bestRecords.get(gameId, game.speed), try games.songPrint(gameId) != nil)
                }
                try Task.checkCancellation()
                state.chart = chart
                state.chartRev = stored.chartRev
                state.bestRec = best
                state.pcm = try await decodeRange(of: game) { value in
                    Task { @MainActor in state.progress = max(state.progress, value) }
                }
                if !printed, let pcm = state.pcm { await rememberSound(of: game, pcm) }
                await background.prepare()
                try Task.checkCancellation()
                state.hasMusic = state.pcm != nil
                state.progress = 1
                state.loaded = true
                evaluate(state)
            } catch {
                if Task.isCancelled || error is CancellationError { return }
                prepare = nil
                screen = .games
                message = Notice(UiText(.s1_msg_game_unreadable), problem: true)
            }
        }
    }

    /// Games from before prints existed get theirs the first time they are played.
    private func rememberSound(of game: GameListItem, _ pcm: DecodedPcm) async {
        try? await offMain { [games] in
            guard let print = SongListener.print(pcm, startMs: game.rangeStartMs, endMs: game.rangeEndMs) else { return }
            try games.setSongPrint(game.id, print)
        }
    }

    /// Nil when there is no song or it cannot be read.
    private func decodeRange(
        of game: GameListItem, onProgress: @escaping @Sendable (Float) -> Void
    ) async throws -> DecodedPcm? {
        guard let song = game.song, let url = files.url(song.uri) else { return nil }
        let end = max(
            min(game.rangeEndMs + GenerationPipeline.decodeTailMs, song.durationMs), game.rangeStartMs + 1)
        do {
            return try await env.decoder.decode(
                url, startUs: max(0, game.rangeStartMs - GenerationPipeline.decodeLeadMs) * 1000, endUs: end * 1000,
                onProgress: onProgress)
        } catch is SongUnavailableException {
            return nil
        } catch is AudioDecodeException {
            return nil
        }
    }

    private func evaluate(_ state: PrepareState) {
        let output = env.audio.currentOutput
        state.output = output
        state.offsetMs = compensation(hasMusic: state.hasMusic)
        let touchMax = device.touchMaxFingers
        state.alerts = PrepareChecks.alerts(
            hasMusic: state.hasMusic, output: output,
            calibrated: output.flatMap(device.calibrationEntry) != nil, simultaneous: state.game.maxSimul,
            touchMax: touchMax, guaranteedFingers: env.guaranteedFingers,
            alreadyWarned: touchMax.map { prefs.wasWarned(state.game.id, chartRev: state.chartRev, fingers: $0) } ?? false,
            answers: state.answers)
        if state.alerts.isEmpty { proceed(state) }
    }

    private func proceed(_ state: PrepareState) {
        if env.audio.inCall {
            state.callNotice = true
            return
        }
        state.callNotice = false
        if device.tutorialSeen { startPrepared(state) } else { screen = .howTo }
    }

    public func retryPrepare() {
        if let prepare { evaluate(prepare) }
    }

    public func acceptMissingMusic() { answer { $0.missingMusicAccepted = true } }

    public func skipCalibration() { answer { $0.calibrationSkipped = true } }

    public func acceptTouchLimit() {
        guard let state = prepare else { return }
        if let fingers = device.touchMaxFingers {
            prefs.markWarned(state.game.id, chartRev: state.chartRev, fingers: fingers)
        }
        answer { $0.touchAccepted = true }
    }

    private func answer(_ change: (inout PrepareAnswers) -> Void) {
        guard let state = prepare else { return }
        change(&state.answers)
        evaluate(state)
    }

    /// S10 and S11 return to S14, which checks again.
    public func backToPrepare() {
        guard let state = prepare else {
            screen = .games
            return
        }
        screen = .prepare
        evaluate(state)
    }

    /// S10 goes back to where it was opened: the paused game or S14.
    public func leaveCalibration() {
        guard let play else { return backToPrepare() }
        play.calibrationClosed()
        screen = .play
    }

    /// S15: understood, start.
    public func tutorialDone() {
        device.tutorialSeen = true
        if let prepare { startPrepared(prepare) } else { screen = .games }
    }

    private func startPrepared(_ state: PrepareState) {
        guard screen != .play, let chart = state.chart else { return }
        let game = state.game
        Task {
            try? await offMain { [games, now = env.nowMs()] in try games.markPlayed(game.id, nowMs: now) }
        }
        beginPlay(
            PlayableSong(
                title: game.title, artist: game.artist, pcm: state.pcm, chart: chart, rangeStartMs: game.rangeStartMs,
                rangeEndMs: game.rangeEndMs, difficulty: game.difficulty, speed: game.speed),
            gameId: game.id, songUri: game.song?.uri)
        state.pcm = nil
    }

    // MARK: Playing (S5 to S7)

    /// Latency to take off for the current output, for judging and for adding notes while playing.
    private func compensation(hasMusic: Bool) -> Int { latency(env.audio.currentOutput, hasMusic: hasMusic).offsetMs }

    private func latency(_ output: OutputDevice?, hasMusic: Bool) -> OutputLatency {
        guard hasMusic else { return OutputLatency(offsetMs: DefaultLatency.touchOnlyMs, basis: .touchOnly) }
        guard let output else { return OutputLatency(offsetMs: DefaultLatency.forKind(.speaker), basis: .preset) }
        return OutputLatency(offsetMs: device.offsetFor(output), basis: device.calibrationEntry(output) == nil ? .preset : .measured)
    }

    public func replay() {
        if let id = result?.gameId { openPrepare(id) }
    }

    func beginPlay(_ song: PlayableSong, gameId: String?, songUri: String?, isTrial: Bool = false) {
        message = nil
        endPlay()
        let saved = settingsState.game
        let options = PlayOptions(
            hitSound: saved.hitSound, hitOnBluetooth: saved.hitSoundBluetooth, refresh: device.refreshChoice)
        let hasMusic = song.pcm != nil
        play = PlayController(
            song: song, options: options, audio: env.audio, hitSoundFile: theme.hitSoundFile.map(resources.url),
            isTrial: isTrial, vibration: saved.haptic ? env.vibration : nil,
            latencyOf: { [weak self] in
                self?.latency($0, hasMusic: hasMusic) ?? OutputLatency(offsetMs: DefaultLatency.touchOnlyMs, basis: .touchOnly)
            }
        ) { [weak self] summary in
            self?.playFinished(song, summary, gameId: gameId, songUri: songUri)
        }
        screen = .play
    }

    private func playFinished(_ song: PlayableSong, _ summary: ScoreSummary, gameId: String?, songUri: String?) {
        if returnToEditor() { return }
        Task {
            var update: BestUpdate?
            if let gameId {
                update = try? await offMain { [bestRecords, now = env.nowMs()] in
                    try bestRecords.record(gameId, song.speed, summary, nowMs: now)
                }
            }
            result = ResultUi(song: song.withoutMusic(), summary: summary, gameId: gameId, songUri: songUri, best: update)
            endPlay()
            screen = .result
        }
    }

    /// Leaves the game without a result.
    public func exitPlay() {
        if returnToEditor() { return }
        endPlay()
        go(.games)
    }

    private func returnToEditor() -> Bool {
        guard let trial = trialFromEditor else { return false }
        trialFromEditor = nil
        guard let editor else { return false }
        endPlay()
        editor.onTrialFinished(trial)
        screen = .edit
        return true
    }

    private func endPlay() {
        play?.release()
        play = nil
    }

    // MARK: Records (S18)

    public func openRecords(_ gameId: String) {
        guard let game = list.first(where: { $0.id == gameId }) else { return }
        let opened = RecordsModel(game: game, store: playRecords)
        records = opened
        message = nil
        screen = .records
        Task { await opened.load() }
    }

    // MARK: Editing (S8)

    public func openEditor(_ gameId: String) {
        Task {
            let loaded: (game: StoredGame?, draft: EditDraft?, best: Bool)
            do {
                loaded = try await offMain { [chartStore, draftStore, bestRecords] in
                    (try chartStore.load(gameId), try draftStore.load(gameId), try bestRecords.exists(gameId))
                }
            } catch {
                message = Notice(UiText(.s1_msg_game_unreadable), problem: true)
                return
            }
            await background.prepare()
            if let stored = loaded.game { showEditor(stored, draft: loaded.draft, hasBestRecord: loaded.best) }
        }
    }

    private func showEditor(_ game: StoredGame, draft: EditDraft?, hasBestRecord: Bool) {
        editor?.release()
        let opened = EditorController(
            game: game,
            services: EditorServices(
                files: files, decoder: env.decoder, audio: env.audio, generator: generator, background: env.background,
                charts: chartStore, drafts: draftStore),
            draft: draft, hasBestRecord: hasBestRecord,
            compensationMs: { [weak self] in self?.compensation(hasMusic: $0) ?? 0 },
            onTrial: { [weak self] song, startMs in
                self?.trialFromEditor = startMs
                self?.beginPlay(song, gameId: nil, songUri: nil, isTrial: true)
            },
            onLeave: { [weak self] in
                self?.editor = nil
                self?.go(.games)
            },
            onReassign: { [weak self] in self?.openReassignPicker(game.gameId) })
        opened.maxFingers = device.touchMaxFingers
        editor = opened
        prepare?.job?.cancel()
        screen = .edit
    }

    // MARK: Settings (S10), backup (S13)

    /// One visit to S10.
    public func makeCalibration() -> CalibrationModel {
        let model = CalibrationModel(settings: settingsState, audio: env.audio)
        calibration = model
        return model
    }

    /// The database was replaced: drop everything that came from the old one.
    private func restored(gameCount: Int) async {
        endPlay()
        trialFromEditor = nil
        editor?.release()
        editor = nil
        generationJob?.cancel()
        song = nil
        result = nil
        importDraft = nil
        sharing = nil
        mismatchPrompt = nil
        selectedId = nil
        settingsState.reload()
        go(.games)
        await loadList()
        message = Notice(UiText(.s13_restored, .int(gameCount)), problem: false)
    }

    // MARK: Lifecycle

    /// The app is no longer in front (scene phase `inactive`).
    public func onHostPaused() {
        if screen == .play { play?.onHostPaused() }
        calibration?.onHostPaused()
        songPreview?.stop()
    }

    /// The app went to the background (scene phase `background`).
    public func onHostStopped() {
        editor?.onHostStopped()
        guard let auto = backup.auto else { return }
        let token = env.background.begin("backup")
        Task {
            await auto.run()
            env.background.end(token)
        }
    }

    /// The app is in front again (scene phase `active`).
    public func onHostResumed() {
        guard listLoaded else { return }
        settingsState.refreshOutput()
        if let songPick { Task { await songPick.load() } }
        reload()
    }

    private func audioInterrupted() {
        settingsState.refreshOutput()
        editor?.onAudioInterrupted()
        songPreview?.stop()
    }
}
