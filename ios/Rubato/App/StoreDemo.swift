#if DEBUG
    import RubatoCore
    import RubatoKit
    import RubatoRender
    import SwiftUI

    /// Opens one App Store screenshot: `-storeDemo play-star|play-snow|range|editor|result|games`, `-storeDemoReady <path>`
    /// for the file written when the screen can be photographed (play stands still for 4 s then), `-storeDemoAt <seconds>` for the moment in the song.
    struct StoreDemo: View {
        static var screen: String? { UserDefaults.standard.string(forKey: "storeDemo") }

        let screen: String
        let model: AppModel

        var body: some View {
            Group {
                if #available(iOS 16, *) { content.persistentSystemOverlays(.hidden) } else { content }
            }
            .task { await run() }
        }

        @ViewBuilder
        private var content: some View {
            switch screen {
            case "range": ThemedRoot(theme: AppTheme.firstSnow) { range }
            case "result": ThemedRoot(theme: AppTheme.starTrail) { result }
            case "games": ThemedRoot(theme: AppTheme.firstSnow) { games }
            default: RootView(model: model)
            }
        }

        private var english: Bool { Localizer.shared.language == .en }
        private var title: String { english ? "Paper Lanterns" : "雪落在港口的那一晚" }
        private var artist: String { english ? "The Harbour Lights" : "南風合唱團" }

        private var games: some View {
            let items = [
                game("a", title, artist, 42, .init(score: 962_340, rank: .s, maxCombo: 287, scoreChartRev: 1)),
                game("b", english ? "Second Snow" : "第二場雪", artist, 67, .init(score: 931_200, rank: .aPlus, maxCombo: 198, scoreChartRev: 1)),
                game("c", english ? "Tide Table" : "潮汐表", english ? "Low Water" : "退潮樂團", 23, .init(score: 1_000_000, rank: .sPlus, maxCombo: 203, scoreChartRev: 1)),
                game("d", english ? "Last Train Home" : "末班車", english ? "Platform Nine" : "九號月台", 88, .init(score: 812_000, rank: .b, maxCombo: 77, scoreChartRev: 1)),
                game("e", english ? "Slow Morning" : "慢慢醒來的早晨", english ? "Low Water" : "退潮樂團", 15, nil),
                game("f", english ? "Rooftop Radio" : "屋頂電台", english ? "Platform Nine" : "九號月台", 54, .init(score: 948_700, rank: .aPlus, maxCombo: 231, scoreChartRev: 1)),
                game("g", english ? "Glass Rain" : "玻璃雨", english ? "Low Water" : "退潮樂團", 36, .init(score: 972_050, rank: .s, maxCombo: 264, scoreChartRev: 1)),
                game("h", english ? "Letters in July" : "七月的信", artist, 29, nil),
            ]
            return GamesView(
                games: items, missing: [], selectedId: "a", sort: .played, loaded: true, failed: false, busy: false, actions: GamesActions())
        }

        private func game(_ id: String, _ title: String, _ artist: String, _ difficulty: Int, _ best: BestRecord?) -> GameListItem {
            GameListItem(
                id: id, song: SongRef(uri: "store-\(id)", source: SongKind.document, title: title, artist: artist, fileName: nil, durationMs: 252_000),
                rangeStartMs: 45_000, rangeEndMs: 135_000, chartRev: 1, difficulty: difficulty, tapCount: 240, holdCount: 40, lineCount: 32,
                maxSimul: 2, createdAt: 0, lastPlayedAt: nil, bests: best.map { [.normal: $0] } ?? [:])
        }

        private var range: some View {
            RangeView(
                song: SongInfo(uri: "a", title: title, artist: artist, durationMs: 252_000), startMs: 45_000, endMs: 135_000, waveform: Self.wave,
                readProgress: nil, noWaveform: false, canPreview: true, previewing: nil, previewNotice: nil, problem: nil, onChange: { _, _ in },
                onPreview: { _ in }, onOtherSong: {}, onCreate: {}, onBack: {})
        }

        private static let wave: [Float] = {
            var seed: UInt64 = 7
            func random() -> Float {
                seed = seed &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407
                return Float(seed >> 40) / Float(1 << 24)
            }
            let parts: [(until: Float, level: Float)] = [(0.08, 0.22), (0.3, 0.5), (0.52, 0.86), (0.6, 0.38), (0.76, 0.6), (0.94, 0.92), (1.01, 0.25)]
            return (0..<1000).map { index in
                let x = Float(index) / 1000
                let level = parts.first { x < $0.until }!.level
                let beat: Float = index % 8 < 2 ? 1 : 0.62
                return level * beat * (0.7 + 0.3 * random())
            }
        }()

        private var result: some View {
            let previous = BestRecord(score: 931_200, rank: .aPlus, maxCombo: 198, scoreChartRev: 1)
            let summary = ScoreSummary(score: 962_340, rank: .s, maxCombo: 287, perfect: 281, great: 24, good: 4, miss: 3)
            return ResultView(
                songUri: "a", title: title, artist: artist, difficulty: 42, speed: .normal, summary: summary, best: BestRecordRule.apply(previous, summary, chartRev: 1),
                onGames: {}, onEdit: {}, onReplay: {})
        }

        private func run() async {
            switch screen {
            case "play-star", "play-snow":
                model.settingsState.setTheme(screen == "play-star" ? "theme_1" : "theme_2")
                Task { await PlayDemo.play(model) }
                while songMs < UserDefaults.standard.double(forKey: "storeDemoAt") * 1000 { await pause(ms: 10) }
            case "editor":
                model.settingsState.setTheme("theme_1")
                await openEditor()
            default: await pause(ms: 3000)
            }
            if let path = UserDefaults.standard.string(forKey: "storeDemoReady") { FileManager.default.createFile(atPath: path, contents: nil) }
            if screen.hasPrefix("play") { usleep(4_000_000) }
        }

        private var songMs: Double {
            guard let play = model.play, play.phase == .playing else { return -1 }
            return play.judgeTime(Int64(CACurrentMediaTime() * 1e9))
        }

        private func openEditor() async {
            while !model.listLoaded || model.list.isEmpty { await pause(ms: 50) }
            guard let demo = model.list.first(where: { $0.song?.uri == DemoSongRef.uri }) else { return }
            if model.screen == .howTo { model.tutorialDone() }
            model.openEditor(demo.id)
            while model.editor?.songState != .ready || model.editor?.waveform == nil { await pause(ms: 50) }
            model.editor?.seekTo(Int64(UserDefaults.standard.double(forKey: "storeDemoAt") * 1000))
            await pause(ms: 3000)
        }
    }
#endif
