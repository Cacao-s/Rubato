#if DEBUG
    import RubatoCore
    import RubatoKit
    import RubatoRender
    import SwiftUI

    struct GalleryTour: View {
        private struct Stop: Hashable {
            let name: String
            let theme: String
            let language: String
            let size: String
        }

        static var requested: Bool { UserDefaults.standard.string(forKey: "gallery") != nil }

        @State private var stop: Stop?
        let model: AppModel?

        var body: some View {
            ZStack {
                if let stop {
                    Gallery(name: stop.name, theme: AppTheme.byId(stop.theme), english: stop.language == "en", size: size(stop.size), model: model).id(stop)
                }
            }
            .task { await run() }
        }

        private func words(_ key: String, _ fallback: String) -> [String] {
            (UserDefaults.standard.string(forKey: key) ?? fallback).split(separator: " ").map(String.init)
        }

        private func size(_ text: String) -> CGSize? {
            let parts = text.split(separator: "x").compactMap { Double($0) }
            return parts.count == 2 ? CGSize(width: parts[0], height: parts[1]) : nil
        }

        private func run() async {
            let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            let folder = UserDefaults.standard.string(forKey: "galleryOut").map { URL(fileURLWithPath: $0, relativeTo: documents) }
            if let folder { try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true) }
            for size in words("gallerySize", "full") {
                for theme in words("galleryTheme", "theme_1") {
                    for language in words("galleryLanguage", "zh") {
                        for name in words("gallery", "s1") {
                            Localizer.shared.setLanguage(language == "en" ? .en : .zhHant)
                            stop = Stop(name: name, theme: theme, language: language, size: size)
                            guard let folder else { continue }
                            await pause(ms: name.hasPrefix("s7") ? 2200 : 700)
                            capture(self.size(size), to: folder.appendingPathComponent("\(size)-\(theme)-\(language)-\(name).png"))
                        }
                    }
                }
            }
            if let folder { try? Data().write(to: folder.appendingPathComponent("done")) }
        }

        private func capture(_ size: CGSize?, to url: URL) {
            guard let window = UIApplication.shared.connectedScenes.compactMap({ ($0 as? UIWindowScene)?.windows.first }).first else { return }
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1.5
            let shown = size.map { size in
                let scale = min(1, window.bounds.width / size.width, window.bounds.height / size.height)
                return CGSize(width: size.width * scale, height: size.height * scale)
            }
            let image = UIGraphicsImageRenderer(size: shown ?? window.bounds.size, format: format).image { _ in
                window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
            }
            try? image.pngData()?.write(to: url)
        }
    }

    struct Gallery: View {
        let name: String
        let theme: ThemeColors
        let english: Bool
        let size: CGSize?
        let model: AppModel?

        var body: some View {
            if let size {
                GeometryReader { proxy in
                    ThemedRoot(theme: theme) { screen }
                        .environment(\.verticalSizeClass, size.height < 480 ? .compact : .regular)
                        .frame(width: size.width, height: size.height)
                        .clipped()
                        .scaleEffect(min(1, proxy.size.width / size.width, proxy.size.height / size.height), anchor: .topLeading)
                }
                .ignoresSafeArea()
            } else {
                ThemedRoot(theme: theme) { screen }
            }
        }

        @ViewBuilder
        private var screen: some View {
            switch name {
            case "s1": games()
            case "s1-missing": games(selected: "b")
            case "s1-empty": games([])
            case "s1-failed": games(failed: true)
            case "s1-notice":
                games()
                NoticeOverlay(notice: Notice(UiText(.s13_restored, .int(30)), problem: false), aboveActions: true) { _ in }
            case "s1-problem":
                games()
                NoticeOverlay(notice: Notice(UiText(.s1_msg_unsupported), problem: true), aboveActions: true) { _ in }
            case "s1-speed": games(speed: .fast)
            case "s2": songs(.rows(rows))
            case "s2-find": songs(.rows(rows), mode: .importFind(label: rows[0].song.label))
            case "s2-empty": songs(.rows([]), query: "zzz")
            case "s2-explain": songs(.explain)
            case "s2-denied": songs(.denied)
            case "s2-none": songs(.noSongs)
            case "s3": range()
            case "s3-reading": range(waveform: Gallery.wave.enumerated().map { $0.offset < 420 ? $0.element : 0 }, progress: 0.42)
            case "s3-opening": range(waveform: nil, progress: 0)
            case "s3-nowave": range(waveform: nil, noWaveform: true)
            case "s3-listening": range(previewing: .start)
            case "s3-problem": range(end: 5_000)
            case "s3-call": range(notice: tr(.s5_call_notice))
            case "s4":
                GenerateRunningView(title: title, range: "0:45–2:15", stage: .melody, progress: 0.4) {}
            case "s4-done": done()
            case "s4-problems": done(["yamnet: compute unit unavailable"])
            case "s4-failed":
                GenerateFailedView(message: tr(.s4_fail_no_rhythm), canRetryRange: true, onOtherSong: {}, onOtherRange: {}, onRetry: {}, onBack: {})
            case "s7": result(.newRecord)
            case "s7-first": result(.first)
            case "s7-speed": result(.newRecord, speed: .fast)
            case "s7-kept": result(.unchanged, changed: true)
            case "s9": if let model { SettingsView(settings: model.settingsState, onOpen: { _ in }, onBack: {}) }
            case "s9-restore":
                if let model { SettingsView(settings: model.settingsState, onOpen: { _ in }, onRestoreDemo: {}, onBack: {}) }
                NoticeOverlay(notice: Notice(UiText(.s9_demo_restored), problem: false)) { _ in }
            case "s10": calibration(.idle(nil))
            case "s10-start": calibration(.idle(.scattered), fromStart: true, saved: nil)
            case "s10-running": calibration(.running, taps: 6)
            case "s10-measured": calibration(.measured(offsetMs: 176), taps: 12)
            case "s11": TouchTestView(previous: 5, onSave: { _ in }, onBack: {})
            case "s12-share":
                games()
                ShareDialog(title: title, busy: false, onSend: {}, onSave: {}, onDismiss: {})
            case "s12": importing()
            case "s12-picked": importing(picked: .init(uri: "a", title: title, durationMs: 252_000, verdict: .fits(offsetMs: 0)))
            case "s12-aligned": importing(picked: .init(uri: "a", title: title, durationMs: 252_500, verdict: .fits(offsetMs: 523)), same: title)
            case "s12-listening": importing(picked: .init(uri: "a", title: title, durationMs: 252_000, verdict: nil), same: title)
            case "s12-sound":
                importing(
                    picked: .init(
                        uri: "a", title: title, durationMs: 252_000,
                        verdict: .differs(SongMismatch(titleDiffers: false, durationDiffers: false, soundDiffers: true))))
            case "s12-differs":
                importing(
                    picked: .init(
                        uri: "a", title: "\(title) (Live)", durationMs: 271_000, verdict: .differs(SongMismatch(titleDiffers: true, durationDiffers: true))),
                    same: title)
            case "s12-imported": importing(picked: .init(uri: "a", title: title, durationMs: 252_000, verdict: .fits(offsetMs: 0)), imported: true)
            case "s13": backup(.saved(atMs: 1_798_287_600_000, .done), others: 1)
            case "s13-waiting": backup(.saved(atMs: 1_798_287_600_000, .waiting), others: 3)
            case "s13-full": backup(.saved(atMs: 1_798_287_600_000, .full), others: 0)
            case "s13-no-cloud": backup(.noCloud, others: nil)
            case "s13-off": backup(.off, others: 0)
            case "s13-never": backup(.never, others: nil)
            case "s13-confirm":
                backup()
                RestoreDialog(backupCount: 30, exportedAt: "2026-12-10 21:30", currentCount: 12, busy: false, onRestore: {}, onExportFirst: {}, onCancel: {})
            case "s14": prepare(loaded: false)
            case "s14-speed": prepare(loaded: false, speed: .double)
            case "s14-missing": prepare(music: false, alert: .missingMusic)
            case "s14-uncalibrated": prepare(alert: .uncalibrated(device: headphones))
            case "s14-touch": prepare(alert: .touchLimit(simultaneous: 7, fingers: 5, guaranteed: 5))
            case "s14-touch-unknown": prepare(alert: .touchLimit(simultaneous: 7, fingers: nil, guaranteed: 5))
            case "s14-call": prepare(call: true)
            case "s15": HowToPlayView(confirmLabel: tr(.how_to_confirm_start), onConfirm: {}, onBack: {})
            case "s16":
                games()
                MismatchDialog(
                    mismatch: SongMismatch(titleDiffers: true, durationDiffers: true), levelTitle: title, levelMs: 252_000, pickedTitle: "\(title) (Live)",
                    pickedMs: 271_000, onUse: {}, onOther: {})
            case "s16-sound":
                games()
                MismatchDialog(
                    mismatch: SongMismatch(titleDiffers: false, durationDiffers: false, soundDiffers: true), levelTitle: title, levelMs: 252_000,
                    pickedTitle: title, pickedMs: 252_000, onUse: {}, onOther: {})
            case "s17": AboutView(licenses: LicenseCatalog(), version: "1.0.0") {}
            case "s18": records(.game, log)
            case "s18-all": records(.all, log)
            case "s18-empty": records(.game, [])
            case "s18-failed": records(.game, nil, failed: true)
            case "s19": background(nil, BackgroundSettings())
            case "s19-picture": background(Gallery.photo, BackgroundSettings(on: true))
            case "s19-clear": background(Gallery.photo, BackgroundSettings(on: true, dim: 0, blur: 0))
            case "s19-off": background(Gallery.photo, BackgroundSettings(on: false))
            case "s19-failed": background(nil, BackgroundSettings(), failed: true)
            default: Text(name)
            }
        }

        private func background(_ picture: CGImage?, _ settings: BackgroundSettings, failed: Bool = false) -> some View {
            BackgroundView(
                picture: picture, loaded: true, busy: false, failed: failed, settings: settings, onChange: { _ in }, onPick: {}, onRemove: {}, onBack: {})
        }

        /// The busiest kind of picture: small bright and dark shapes in every color.
        private static let photo: CGImage? = {
            let size = CGSize(width: 960, height: 720)
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            var seed: UInt64 = 3
            func random() -> CGFloat {
                seed = seed &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407
                return CGFloat(seed >> 40) / CGFloat(1 << 24)
            }
            return UIGraphicsImageRenderer(size: size, format: format).image { context in
                for _ in 0..<900 {
                    UIColor(hue: random(), saturation: 0.3 + random() * 0.7, brightness: random() < 0.5 ? 1 : 0.2, alpha: 1).setFill()
                    let edge = 14 + random() * 70
                    let spot = CGRect(x: random() * size.width - edge / 2, y: random() * size.height - edge / 2, width: edge, height: edge)
                    if random() < 0.5 { context.cgContext.fillEllipse(in: spot) } else { context.cgContext.fill(spot) }
                }
            }.cgImage
        }()

        private var title: String { english ? "Paper Lanterns" : "雪落在港口的那一晚" }
        private var artist: String { english ? "The Harbour Lights" : "南風合唱團" }
        private let headphones = OutputDevice(kind: .bluetooth, name: "Buds X")

        private func game(_ id: String, _ title: String?, _ artist: String?, _ difficulty: Int, _ best: BestRecord?, start: Int64 = 45_000, rev: Int = 1, speed: PlaySpeed? = nil) -> GameListItem {
            GameListItem(
                id: id, song: SongRef(uri: "song-\(id)", source: SongKind.document, title: title, artist: artist, fileName: nil, durationMs: 252_000),
                rangeStartMs: start, rangeEndMs: start + 90_000, chartRev: rev, difficulty: difficulty, tapCount: 240, holdCount: 40, lineCount: 32,
                maxSimul: 2, createdAt: 0, lastPlayedAt: nil, bests: best.map { [.normal: $0] } ?? [:], ownSpeed: speed)
        }

        private var sample: [GameListItem] {
            [
                game("a", title, artist, 42, BestRecord(score: 962_340, rank: .s, maxCombo: 287, scoreChartRev: 1), rev: 2),
                game("b", english ? "A very long song title that never seems to end" : "一首歌名很長很長、長到一行放不下的歌（現場版）", artist, 67, BestRecord(score: 931_200, rank: .aPlus, maxCombo: 198, scoreChartRev: 1)),
                game("c", "Rubato", "Cacao", 15, nil),
                game("d", nil, nil, 88, BestRecord(score: 812_000, rank: .b, maxCombo: 77, scoreChartRev: 1)),
                game("e", english ? "Second Snow" : "第二場雪", artist, 100, BestRecord(score: 1_000_000, rank: .sPlus, maxCombo: 512, scoreChartRev: 1)),
                game("f", english ? "Tide Table" : "潮汐表", artist, 7, nil),
            ]
        }

        private func games(_ games: [GameListItem]? = nil, selected: String = "a", failed: Bool = false, speed: PlaySpeed? = nil) -> some View {
            var games = games ?? sample
            if let speed { games[0] = game("a", title, artist, 42, BestRecord(score: 962_340, rank: .s, maxCombo: 287, scoreChartRev: 1), speed: speed) }
            return GamesView(
                games: games, missing: ["b"], selectedId: selected, sort: .played, loaded: true, failed: failed, busy: false, actions: GamesActions())
        }

        private var rows: [SongListing.Row] {
            let songs = [
                DeviceSong(uri: "1", title: title, artist: artist, durationMs: 252_000, fileName: nil),
                DeviceSong(uri: "2", title: "Rubato", artist: "Cacao", durationMs: 215_000, fileName: nil),
                DeviceSong(uri: "3", title: english ? "A very long song title that never seems to end" : "一首歌名很長很長、長到一行放不下的歌（現場版）", artist: nil, durationMs: 308_000, fileName: nil),
                DeviceSong(uri: "4", title: nil, artist: nil, durationMs: 167_000, fileName: "demo-track.m4a"),
                DeviceSong(uri: "5", title: english ? "Tide Table" : "潮汐表", artist: artist, durationMs: 198_000, fileName: nil),
                DeviceSong(uri: "6", title: english ? "Second Snow" : "第二場雪", artist: artist, durationMs: 240_000, fileName: nil),
            ]
            return SongListing.rows(songs, query: "", createdUris: ["2"], hint: name == "s2-find" ? SongLabel(title: title, artist: artist, fileName: nil, durationMs: 252_000) : nil)
        }

        private func songs(_ content: SongPickContent, mode: PickMode = .newGame, query: String = "") -> some View {
            SongPickView(
                mode: mode, content: content, busy: false, query: .constant(query), onAllow: {}, onOpenSettings: {}, onPickFile: {}, onPick: { _ in }, onBack: {})
        }

        private func range(end: Int64 = 90_000, waveform: [Float]? = Gallery.wave, progress: Double? = nil, noWaveform: Bool = false, previewing: RangePreview? = nil, notice: String? = nil) -> some View {
            RangeView(
                song: SongInfo(uri: "a", title: title, artist: artist, durationMs: 252_000), startMs: 0, endMs: end, waveform: waveform, readProgress: progress,
                noWaveform: noWaveform, canPreview: true, previewing: previewing, previewNotice: notice, problem: end < 10_000 ? .s31_problem_too_short : nil, onChange: { _, _ in },
                onPreview: { _ in }, onOtherSong: {}, onCreate: {}, onBack: {})
        }

        private static let wave: [Float] = (0..<1000).map { index in
            let x = Float(index) / 1000
            return 0.12 + 0.7 * abs(sin(x * 9)) * (0.55 + 0.45 * abs(sin(x * 140 + sin(x * 37) * 3)))
        }

        private func done(_ problems: [String] = []) -> some View {
            GenerateDoneView(
                songUri: "a", title: title, difficulty: 42, tap: 240, hold: 40, line: 32, startMs: 45_000, endMs: 135_000, modelProblems: problems, onGames: {},
                onEdit: {}, onPlay: {})
        }

        private func result(_ outcome: BestOutcome, changed: Bool = false, speed: PlaySpeed = .normal) -> some View {
            let previous = BestRecord(score: 931_200, rank: .aPlus, maxCombo: 198, scoreChartRev: 1)
            let summary = ScoreSummary(score: 962_340, rank: .s, maxCombo: 287, perfect: 250, great: 30, good: 5, miss: 7)
            return ResultView(
                songUri: "a", title: title, artist: artist, difficulty: 42, speed: speed, summary: summary,
                best: Gallery.update(outcome, previous: previous, summary: summary, changed: changed), onGames: {}, onEdit: {}, onReplay: {})
        }

        private static func update(_ outcome: BestOutcome, previous: BestRecord, summary: ScoreSummary, changed: Bool) -> BestUpdate {
            switch outcome {
            case .first: BestRecordRule.apply(nil, summary, chartRev: 1)
            case .newRecord: BestRecordRule.apply(previous, summary, chartRev: 1)
            default:
                BestRecordRule.apply(BestRecord(score: 990_000, rank: .sPlus, maxCombo: 312, scoreChartRev: 1), summary, chartRev: changed ? 2 : 1)
            }
        }

        private func calibration(_ phase: CalibrationPhase, taps: Int = 0, fromStart: Bool = false, saved: Int? = 182) -> some View {
            CalibrationView(
                phase: phase, tapCount: taps, device: headphones, savedMs: saved, offsetMs: saved ?? 220, fromStart: fromStart, onBegin: {}, onTap: { _ in },
                onRetry: {}, onSave: {}, onAdjust: { _ in }, onSkip: fromStart ? {} : nil, onBack: {})
        }

        private func importing(picked: ImportView.Picked? = nil, same: String? = nil, imported: Bool = false) -> some View {
            ImportView(
                level: .init(
                    title: title, artist: artist, durationMs: 252_000, startMs: 45_000, endMs: 135_000, difficulty: 42, maxSimul: 2, tap: 240, hold: 40, line: 32),
                picked: picked, sameSongTitle: same, imported: imported, busy: false, onPickSong: {}, onImport: { _ in }, onPlay: {}, onBack: {})
        }

        private var log: [PlayRecord] {
            let plays: [(String, Double, PlaySpeed, Int64, Rank, Int, [Int])] = [
                (title, 0.4, .normal, 962_340, .s, 287, [250, 30, 5, 7]), (title, 3, .fast, 881_020, .a, 143, [201, 61, 12, 18]),
                ("Rubato", 26, .normal, 1_000_000, .sPlus, 312, [312, 0, 0, 0]), (title, 28, .double, 603_900, .c, 52, [118, 74, 31, 69]),
                (english ? "A very long song title that never seems to end" : "一首歌名很長很長、長到一行放不下的歌（現場版）", 52, .normal, 931_200, .aPlus, 198, [233, 41, 9, 9]),
                (title, 200, .normal, 812_000, .b, 77, [160, 88, 20, 24]), ("Rubato", 900, .normal, 790_310, .bPlus, 101, [171, 70, 30, 41]),
            ]
            return plays.enumerated().map { index, play in
                PlayRecord(
                    id: String(index), gameId: "a", playedAt: Int64((Date().timeIntervalSince1970 - play.1 * 3600) * 1000), speed: play.2,
                    summary: ScoreSummary(score: play.3, rank: play.4, maxCombo: play.5, perfect: play.6[0], great: play.6[1], good: play.6[2], miss: play.6[3]),
                    songUri: "song", label: SongLabel(title: play.0, artist: artist, fileName: nil, durationMs: 252_000))
            }
        }

        private func records(_ scope: RecordsModel.Scope, _ records: [PlayRecord]?, failed: Bool = false) -> some View {
            RecordsView(title: title, records: records, failed: failed, scope: .constant(scope), onStart: {}, onRetry: {}, onBack: {})
        }

        /// `others`: backups of other devices; nil when there is none at all.
        private func backup(_ status: AutoBackup.Status = .never, others: Int? = nil) -> some View {
            let backups = (0..<(others.map { $0 + 1 } ?? 0)).map {
                CloudBackup(
                    url: URL(fileURLWithPath: "/\($0)"), device: $0 == 1 ? "iPad" : "iPhone", changedAtMs: 1_798_287_600_000 - Int64($0) * 700_000_000, isMine: $0 == 0)
            }
            return BackupView(
                auto: .init(isOn: status != .off, status: status, backups: backups, onToggle: { _ in }, onRestore: { _ in }), gameCount: 12,
                lastExport: "2026-12-10 21:30", busy: false, onExport: {}, onPick: {}, onBack: {})
        }

        private func prepare(loaded: Bool = true, music: Bool = true, call: Bool = false, alert: PrepareAlert? = nil, speed: PlaySpeed? = nil) -> some View {
            let game = game("a", title, artist, 42, sample[0].best, rev: 2, speed: speed)
            return PrepareView(
                game: game, best: game.best, chartChanged: true, progress: 0.65, loaded: loaded, hasMusic: music, output: headphones, offsetMs: music ? 182 : 40,
                callNotice: call, alert: alert, actions: PrepareActions())
        }
    }

    extension DeviceSong {
        fileprivate var label: SongLabel { SongLabel(title: title, artist: artist, fileName: fileName, durationMs: durationMs) }
    }
#endif
