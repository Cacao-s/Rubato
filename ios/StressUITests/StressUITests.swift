import XCTest

/// Every screen with a library of a thousand games. Skipped unless docs/scripts/stress-ios.sh runs it:
/// that puts the library in, adds a monitor of the main thread, and cuts its log by the marks written here.
@MainActor
final class StressUITests: XCTestCase {
    private let environment = ProcessInfo.processInfo.environment
    private var app: XCUIApplication!
    private var marks: FileHandle?

    override func setUp() async throws {
        try XCTSkipUnless(environment["STRESS_OUT"] != nil, "Run docs/scripts/stress-ios.sh.")
        continueAfterFailure = false
        let path = environment["STRESS_OUT"]! + "/marks.tsv"
        if !FileManager.default.fileExists(atPath: path) {
            FileManager.default.createFile(atPath: path, contents: nil)
        }
        marks = FileHandle(forWritingAtPath: path)
        try marks?.seekToEnd()
    }

    func test1List() {
        launch()
        phase("list: idle", settle: 8) {}
        phase("list: scroll 40 screens") { scroll(40) }
        phase("list: scroll 160 more") { scroll(160) }
        phase("list: select 6 games") {
            let rows = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 's1.game.'"))
            for index in 0..<6 {
                let row = rows.element(boundBy: index % max(1, rows.count))
                if row.isHittable { row.tap() }
            }
        }
        phase("list: sort by title") {
            tap("s1.sort")
            app.buttons["Title"].firstMatch.tap()
        }
        phase("list: share dialog") {
            tap("s1.share")
            see("s12.cancel")
            tap("s12.cancel")
        }
        phase("list: settings and back, 4 times") {
            for _ in 0..<4 {
                tap("s1.settings")
                tap("s9.back")
                see("s1.settings")
            }
        }
        phase("list: idle at the end", settle: 8) {}
    }

    func test2Editor() {
        launch()
        phase("editor: open") { openEditor() }
        phase("editor: play 10 s", settle: 0) {
            tap("s8.play")
            sleep(10)
            tap("s8.play")
        }
        let stage = element("s8.stage")
        phase("editor: add 10 notes") {
            for index in 0..<10 {
                tap("s8.stepForward")
                stage.coordinate(withNormalizedOffset: CGVector(dx: 0.1 + 0.08 * Double(index), dy: 0.35)).tap()
            }
        }
        phase("editor: undo and redo 8 times") {
            for _ in 0..<8 { app.buttons["s8.undo"].tap() }
            for _ in 0..<8 { app.buttons["s8.redo"].tap() }
        }
        phase("editor: density slider") {
            tap("s8.density")
            let slider = app.sliders["s30.slider"]
            XCTAssertTrue(slider.waitForExistence(timeout: 10))
            for position in [0.1, 0.9, 0.3, 0.7] { slider.adjust(toNormalizedSliderPosition: position) }
            tap("s30.done")
        }
        phase("editor: drag the timeline") {
            let timeline = element("s8.timeline")
            let from = timeline.coordinate(withNormalizedOffset: CGVector(dx: 0.05, dy: 0.5))
            from.press(forDuration: 0.05, thenDragTo: timeline.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)))
        }
        phase("editor: save") {
            tap("s8.save")
            sleep(1)
        }
        phase("editor: leave") {
            tap("s8.back")
            see("s1.edit")
        }
        phase("editor: in and out 8 times") {
            for _ in 0..<8 {
                openEditor()
                tap("s8.back")
                see("s1.edit")
            }
        }
        phase("editor: list afterwards, idle", settle: 8) {}
    }

    func test3Play() {
        launch()
        phase("play: prepare five dense minutes") { startPlaying() }
        phase("play: 40 s", settle: 0) { sleep(40) }
        phase("play: pause and resume") {
            tap("s5.pause")
            tap("s6.resume")
        }
        sleep(4)
        phase("play: leave") { leavePlaying() }
        phase("play: in and out 5 times") {
            for _ in 0..<5 {
                startPlaying()
                leavePlaying()
            }
        }
        phase("play: list afterwards, idle", settle: 8) {}
        phase("play: prepare from a two hour song") {
            app.buttons.matching(NSPredicate(format: "label CONTAINS 'B Two Hours'")).firstMatch.tap()
            startPlaying()
        }
        leavePlaying()
    }

    func test4Result() {
        launch()
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'Song 0002'")).firstMatch.tap()
        startPlaying()
        phase("result: play to the end") { see("s7.games", timeout: 130) }
        phase("result: list afterwards, idle", settle: 8) { tap("s7.games") }
    }

    func test5Create() {
        launch()
        phase("create: read the song") {
            tap("s1.add")
            tap("s2.pickFile")
            pickFile("stress-five")
            see("s3.create", timeout: 60)
            sleep(4)
        }
        phase("create: choose the longest range") {
            element("s3.end.plus").press(forDuration: 6)
        }
        phase("create: make the level", settle: 2) {
            tap("s3.create")
            see("s4.done", timeout: 300)
        }
        phase("create: list afterwards, idle", settle: 8) { tap("s4.games") }
    }

    private func openEditor() {
        tap("s1.edit")
        see("s8.stage", timeout: 30)
        let loading = app.staticTexts["s8.loading"]
        let end = Date().addingTimeInterval(60)
        while loading.exists, Date() < end { usleep(50_000) }
    }

    private func startPlaying() {
        tap("s1.start")
        let end = Date().addingTimeInterval(90)
        while !element("s5.pause").exists, Date() < end {
            if app.buttons["s14.skip"].exists { app.buttons["s14.skip"].tap() }
            usleep(100_000)
        }
        see("s5.pause")
    }

    private func leavePlaying() {
        tap("s5.pause")
        tap("s6.end")
        app.buttons["s6.end"].tap()
        see("s1.start")
    }

    private func pickFile(_ name: String) {
        let file = app.descendants(matching: .any).matching(
            NSPredicate(
                format: "label BEGINSWITH %@ AND (elementType == %d OR elementType == %d)", name,
                XCUIElement.ElementType.cell.rawValue, XCUIElement.ElementType.staticText.rawValue)
        ).firstMatch
        if !file.waitForExistence(timeout: 6) {
            if app.buttons["Browse"].exists { app.buttons["Browse"].firstMatch.tap() }
            let place = app.staticTexts["On My iPhone"].firstMatch
            if place.waitForExistence(timeout: 4) { place.tap() }
        }
        XCTAssertTrue(file.waitForExistence(timeout: 8), name)
        let spot = app.coordinate(withNormalizedOffset: .zero)
            .withOffset(CGVector(dx: file.frame.midX, dy: file.frame.midY))
        for _ in 0..<5 where file.exists && app.navigationBars.count > 0 {
            spot.tap()
            sleep(2)
        }
        if app.buttons["Open"].exists, app.buttons["Open"].isHittable { app.buttons["Open"].firstMatch.tap() }
    }

    private func launch() {
        app = XCUIApplication()
        app.launchArguments = [
            "-AppleLanguages", "(en)", "-AppleLocale", "en_US", "-tutorial_seen", "YES", "-demo_seeded", "YES",
        ]
        app.launchEnvironment = [
            "DYLD_INSERT_LIBRARIES": environment["STRESS_DYLIB"] ?? "",
            "STALLMON_OUT": environment["STRESS_OUT"]! + "/stallmon.tsv",
            "STALLMON_APP": "Rubato",
        ]
        phase("launch", settle: 3) {
            app.launch()
            see("s1.start", timeout: 60)
        }
    }

    private func element(_ id: String) -> XCUIElement {
        app.descendants(matching: .any).matching(identifier: id).firstMatch
    }

    private func tap(_ id: String) {
        XCTAssertTrue(element(id).waitForExistence(timeout: 20), id)
        element(id).tap()
    }

    private func see(_ id: String, timeout: TimeInterval = 20) {
        XCTAssertTrue(element(id).waitForExistence(timeout: timeout), id)
    }

    private func scroll(_ times: Int) {
        let list = app.coordinate(withNormalizedOffset: CGVector(dx: 0.25, dy: 0.85))
        let top = app.coordinate(withNormalizedOffset: CGVector(dx: 0.25, dy: 0.25))
        for _ in 0..<times { list.press(forDuration: 0.01, thenDragTo: top, withVelocity: .fast, thenHoldForDuration: 0) }
    }

    private func phase(_ name: String, settle: UInt32 = 1, _ body: () -> Void) {
        mark(name, "begin")
        body()
        sleep(settle)
        mark(name, "end")
    }

    private func mark(_ name: String, _ edge: String) {
        marks?.write(Data("\(Date().timeIntervalSince1970)\t\(name)\t\(edge)\n".utf8))
    }
}
