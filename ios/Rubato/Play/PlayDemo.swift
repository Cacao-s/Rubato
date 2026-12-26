#if DEBUG
    import Darwin
    import RubatoCore
    import RubatoKit
    import UIKit
    import os

    /// Plays the demo level by itself and measures it. Launch with `-playDemo YES`, and optionally `-playDemoTheme theme_2`
    /// `-playDemoSpeed 150`, `-playDemoPicture <image file>` and `-playDemoSeconds 60`. One line every ten seconds and a total go to the log (category `play-demo`) and to
    /// Library/Caches/play-demo.log. `-generateDemo YES` first times the making of a level from 90 s of the demo song, without saving it.
    /// `-playDemoOutput YES` instead starts the demo level and, two seconds later, acts as if Bluetooth headphones were connected.
    @MainActor
    final class PlayDemo: NSObject {
        private static let log = Logger(subsystem: "com.zeyanlin.rubato", category: "play-demo")
        private static let file = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("play-demo.log")

        private let controller: PlayController
        private let theme: String
        private let seconds: Double
        private var player: AutoPlayer
        private var link: CADisplayLink?
        private var observer: CFRunLoopObserver?
        private var wokeAt: Double?
        private var last: Double?
        private var started = 0.0
        private var part = FrameTimes()
        private var total = FrameTimes()

        static func runIfRequested(_ model: AppModel?) async {
            let defaults = UserDefaults.standard
            if defaults.bool(forKey: "generateDemo") { await timeGeneration() }
            guard defaults.bool(forKey: "playDemo"), let model else { return }
            if let theme = defaults.string(forKey: "playDemoTheme") { model.settingsState.setTheme(theme) }
            if let speed = PlaySpeed(rawValue: defaults.integer(forKey: "playDemoSpeed")) { model.settingsState.setSpeed(speed) }
            if let path = defaults.string(forKey: "playDemoPicture") { await model.background.choose(FileManager.default.contents(atPath: path)) }
            if defaults.bool(forKey: "playDemoOutput") {
                let controller = await start(model)
                await pause(ms: 2_000)
                controller?.pretendOutput(OutputDevice(kind: .bluetooth, name: "Buds X"))
                return
            }
            await play(model, seconds: defaults.double(forKey: "playDemoSeconds"))
        }

        private static func timeGeneration() async {
            let env = AppEnvironment.live()
            let files = SongFiles(root: env.directory, resources: env.resources, library: env.library)
            let song = SongInfo(uri: DemoSongRef.uri, title: nil, artist: nil, durationMs: 94_000)
            let started = CACurrentMediaTime()
            do {
                let made = try await GenerationPipeline(files: files, decoder: env.decoder).run(song, startMs: 0, endMs: 90_000) { _, _ in }
                write(
                    "generate-demo \(model()) total=\(Int((CACurrentMediaTime() - started) * 1000))ms decode=\(made.decodeMs) analysis=\(made.analysisMs) model=\(made.modelMs) notes=\(made.generateMs) problems=\(made.modelProblems) memory=\(footprintMB())MB")
            } catch {
                write("generate-demo failed: \(error)")
            }
        }

        static func play(_ model: AppModel, seconds limit: Double = 0) async {
            guard let controller = await start(model) else { return write("play-demo failed: the demo level did not start, screen \(model.screen)") }
            let demo = PlayDemo(controller, theme: model.theme.id, seconds: limit > 0 ? limit : 88)
            demo.begin()
            while demo.link != nil { try? await Task.sleep(nanoseconds: 200_000_000) }
        }

        private static func start(_ model: AppModel) async -> PlayController? {
            for tick in 0..<600 {
                if let play = model.play, play.phase == .playing { return play }
                if model.screen == .games, model.listLoaded, tick % 50 == 0, let demo = model.list.first(where: { $0.song?.uri == DemoSongRef.uri }) {
                    model.openPrepare(demo.id)
                }
                if model.screen == .howTo { model.tutorialDone() }
                switch model.prepare?.alerts.first {
                case .uncalibrated: model.skipCalibration()
                case .touchLimit: model.acceptTouchLimit()
                case .missingMusic: model.acceptMissingMusic()
                case nil: break
                }
                try? await Task.sleep(nanoseconds: 100_000_000)
            }
            return nil
        }

        private init(_ controller: PlayController, theme: String, seconds: Double) {
            self.controller = controller
            self.theme = theme
            self.seconds = seconds
            player = AutoPlayer(notes: controller.game.notes, sweep: controller.game.sweep)
        }

        private func begin() {
            let screen = UIScreen.main
            Self.write(
                "play-demo start \(theme) \(Self.model()) iOS \(UIDevice.current.systemVersion) \(Int(screen.bounds.width))x\(Int(screen.bounds.height))@\(Int(screen.scale))x \(screen.maximumFramesPerSecond) Hz")
            started = CACurrentMediaTime()
            let link = CADisplayLink(target: self, selector: #selector(tick))
            link.preferredFrameRateRange = CAFrameRateRange(minimum: 80, maximum: 120, preferred: 120)
            link.add(to: .main, forMode: .common)
            self.link = link
            let activities = CFRunLoopActivity.afterWaiting.rawValue | CFRunLoopActivity.beforeWaiting.rawValue
            observer = CFRunLoopObserverCreateWithHandler(nil, activities, true, .max) { [weak self] _, activity in
                MainActor.assumeIsolated { self?.runLoop(activity) }
            }
            CFRunLoopAddObserver(CFRunLoopGetMain(), observer, .commonModes)
        }

        private func end() {
            link?.invalidate()
            link = nil
            if let observer { CFRunLoopRemoveObserver(CFRunLoopGetMain(), observer, .commonModes) }
            total.add(part)
            Self.write("play-demo total \(theme) \(total.summary) combo=\(controller.game.combo()) memory=\(Self.footprintMB())MB")
        }

        @objc private func tick(_ link: CADisplayLink) {
            guard controller.phase == .playing, CACurrentMediaTime() - started < seconds else { return end() }
            let touches = player.events(until: controller.judgeTime(Int64(CACurrentMediaTime() * 1e9)))
            if !touches.isEmpty { controller.onTouch(touches) }
            if let last {
                part.frame(link.timestamp - last, refresh: link.duration)
                if link.timestamp - last > 0.05 {
                    Self.write(String(format: "play-demo hitch %.0fms at=%.2fs song=%.0fms", (link.timestamp - last) * 1000, link.timestamp - started, controller.scene.displayMs))
                }
            }
            last = link.timestamp
            if part.elapsed >= 10 {
                Self.write("play-demo \(theme) at=\(Int(link.timestamp - started))s \(part.summary)")
                total.add(part)
                part = FrameTimes()
            }
        }

        private func runLoop(_ activity: CFRunLoopActivity) {
            if activity == .afterWaiting {
                wokeAt = CACurrentMediaTime()
            } else if let woke = wokeAt {
                part.busy.append(CACurrentMediaTime() - woke)
                wokeAt = nil
            }
        }

        private static func write(_ line: String) {
            log.notice("\(line, privacy: .public)")
            let data = Data((line + "\n").utf8)
            if let handle = try? FileHandle(forWritingTo: file) {
                handle.seekToEndOfFile()
                handle.write(data)
                try? handle.close()
            } else {
                try? data.write(to: file)
            }
        }

        private static func model() -> String {
            var info = utsname()
            uname(&info)
            return withUnsafeBytes(of: &info.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
        }

        private static func footprintMB() -> Int {
            var info = task_vm_info_data_t()
            var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<integer_t>.size)
            _ = withUnsafeMutablePointer(to: &info) {
                $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) { task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count) }
            }
            return Int(info.phys_footprint >> 20)
        }
    }

    private struct FrameTimes {
        var elapsed = 0.0
        var busy: [Double] = []
        private var frames = 0
        private var dropped = 0
        private var longest = 0.0

        mutating func frame(_ gap: Double, refresh: Double) {
            elapsed += gap
            frames += 1
            dropped += max(Int((gap / refresh).rounded()) - 1, 0)
            longest = max(longest, gap)
        }

        mutating func add(_ other: FrameTimes) {
            elapsed += other.elapsed
            busy += other.busy
            frames += other.frames
            dropped += other.dropped
            longest = max(longest, other.longest)
        }

        var summary: String {
            let sorted = busy.sorted()
            func ms(_ share: Double) -> Double { sorted.isEmpty ? 0 : sorted[Int(Double(sorted.count - 1) * share)] * 1000 }
            return String(
                format: "seconds=%.1f frames=%d fps=%.1f dropped=%d longest=%.1fms main-thread median=%.2fms p95=%.2fms max=%.2fms", elapsed, frames,
                Double(frames) / max(elapsed, 0.001), dropped, longest * 1000, ms(0.5), ms(0.95), ms(1))
        }
    }

    private struct AutoPlayer {
        private let events: [TouchEvent]
        private var next = 0

        init(notes: [Note], sweep: Sweep) {
            events = notes.enumerated().flatMap { index, note -> [TouchEvent] in
                func touch(_ ms: Double, _ action: TouchAction, _ x: Double) -> TouchEvent {
                    TouchEvent(timeMs: ms, pointerId: index, action: action, x: x, y: sweep.yAt(ms))
                }
                let start = Double(note.t)
                switch note {
                case .tap: return [touch(start, .down, note.x), touch(start + 40, .up, note.x)]
                case .hold(let hold): return [touch(start, .down, note.x), touch(start + Double(hold.durationMs), .up, note.x)]
                case .line(let line):
                    var events = [touch(start, .down, note.x)]
                    var (fromX, fromMs) = (note.x, start)
                    for point in line.points {
                        let toMs = Double(point.t)
                        for ms in stride(from: fromMs + 8, to: toMs, by: 8) {
                            events.append(touch(ms, .move, fromX + (point.x - fromX) * (ms - fromMs) / (toMs - fromMs)))
                        }
                        (fromX, fromMs) = (point.x, toMs)
                    }
                    return events + [touch(fromMs, .move, fromX), touch(fromMs + 1, .up, fromX)]
                }
            }.sorted { $0.timeMs < $1.timeMs }
        }

        mutating func events(until ms: Double) -> [TouchEvent] {
            let first = next
            while next < events.count, events[next].timeMs <= ms { next += 1 }
            return Array(events[first..<next])
        }
    }
#endif
