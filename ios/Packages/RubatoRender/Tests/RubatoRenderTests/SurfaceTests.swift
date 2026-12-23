import RubatoCore
import SwiftUI
import Testing

@testable import RubatoRender

@Suite(.timeLimit(.minutes(1)))
struct TouchTrackerTests {
    private final class Finger {}

    private let layout = PlayLayout.fit(surfaceWidth: 874, surfaceHeight: 393)
    private let a = Finger(), b = Finger(), c = Finger()

    private func sample(_ finger: Finger, _ seconds: Double, x: Double = 0.5, y: Double = 0.5) -> FingerSample {
        FingerSample(finger: ObjectIdentifier(finger), seconds: seconds, location: layout.point(x, y))
    }

    private func milliseconds(_ hostNanos: Int64) -> Double { Double(hostNanos) / 1e6 }

    @Test func aFingerKeepsItsIdAndAFreedIdIsReused() {
        var tracker = TouchTracker()
        #expect(tracker.events(.down, [sample(a, 1), sample(b, 1.001)], layout: layout, timeMs: milliseconds).map(\.pointerId) == [0, 1])
        #expect(tracker.events(.up, [sample(a, 1.1)], layout: layout, timeMs: milliseconds).map(\.pointerId) == [0])
        #expect(tracker.events(.down, [sample(c, 1.2)], layout: layout, timeMs: milliseconds).map(\.pointerId) == [0])
        #expect(tracker.events(.move, [sample(b, 1.3)], layout: layout, timeMs: milliseconds).map(\.pointerId) == [1])
    }

    @Test func coalescedSamplesOfSeveralFingersComeOutInTimeOrder() {
        var tracker = TouchTracker()
        _ = tracker.events(.down, [sample(a, 1), sample(b, 1)], layout: layout, timeMs: milliseconds)
        let moves = tracker.events(
            .move, [sample(a, 1.004), sample(a, 1.012), sample(b, 1.002), sample(b, 1.010)], layout: layout, timeMs: milliseconds)
        #expect(moves.map(\.timeMs) == [1002, 1004, 1010, 1012])
        #expect(moves.map(\.pointerId) == [1, 0, 1, 0])
    }

    @Test func positionsAreInPlayAreaCoordinatesEvenBesideIt() throws {
        var tracker = TouchTracker()
        let inside = try #require(tracker.events(.down, [sample(a, 1, x: 0.25, y: 0.8)], layout: layout, timeMs: milliseconds).first)
        #expect(abs(inside.x - 0.25) < 1e-4 && abs(inside.y - 0.8) < 1e-4)
        let edge = FingerSample(finger: ObjectIdentifier(b), seconds: 1, location: .zero)
        #expect(tracker.events(.down, [edge], layout: layout, timeMs: milliseconds)[0].x < 0)
    }

    @Test func fingersFromBeforeACancelAreIgnored() {
        var tracker = TouchTracker()
        _ = tracker.events(.down, [sample(a, 1)], layout: layout, timeMs: milliseconds)
        tracker.removeAll()
        #expect(tracker.events(.move, [sample(a, 1.1)], layout: layout, timeMs: milliseconds).isEmpty)
        #expect(tracker.events(.up, [sample(a, 1.2)], layout: layout, timeMs: milliseconds).isEmpty)
    }

    @Test func aTapThroughTheTrackerScoresPerfect() {
        let scene = PlayFixtures.scene([PlayFixtures.tap(0.3, 0.4)], at: 0.4)
        let note = scene.game.notes[0]
        var tracker = TouchTracker()
        let offset = 5_000.0
        let finger = FingerSample(
            finger: ObjectIdentifier(a), seconds: (Double(note.t) + offset + 12) / 1000, location: layout.point(note.x, note.headY(scene.game.sweep)))
        scene.game.onTouch(
            tracker.events(.down, [finger], layout: layout, timeMs: { Double($0) / 1e6 - offset }), cues: PlayGame.HitCount())
        PlayFixtures.settle(scene)
        #expect(scene.frame.effects.map(\.grade) == [.perfect])
    }
}

@MainActor
@Suite(.timeLimit(.minutes(1)))
struct FrameClockTests {
    @Test func itStopsWhenTheFrameSaysSoAndStartsAgainWhenWoken() {
        let clock = FrameClock()
        var wantsNext = true
        var presented: [Int64] = []
        clock.onFrame = {
            presented.append($0)
            return wantsNext
        }
        clock.start()
        clock.step(presentNanos: 1)
        wantsNext = false
        clock.step(presentNanos: 2)
        #expect(!clock.isRunning)
        clock.step(presentNanos: 3)
        #expect(presented == [1, 2])
        clock.wake()
        clock.step(presentNanos: 4)
        #expect(presented == [1, 2, 4])
        #expect(clock.frame == 3)
    }

    @Test func aWakeDuringTheLastFrameIsNotLost() {
        let clock = FrameClock()
        clock.onFrame = { [unowned clock] _ in
            clock.wake()
            return false
        }
        clock.start()
        clock.step(presentNanos: 1)
        #expect(clock.isRunning)
    }

    @Test func nothingRunsWhileTheSurfaceIsGone() {
        let clock = FrameClock()
        clock.start()
        clock.stop()
        clock.wake()
        #expect(!clock.isRunning)
    }

    @Test func aFrameIsSeenOneRefreshAfterTheOneItIsCommittedFor() {
        let onTime = FrameClock.presentSeconds(timestamp: 10, target: 10.01, now: 10.001)
        #expect(abs(onTime - 10.02) < 1e-9)
        let oneRefreshLate = FrameClock.presentSeconds(timestamp: 10, target: 10.01, now: 10.0105)
        #expect(abs(oneRefreshLate - 10.03) < 1e-9)
    }

    @Test func aStepRedrawsTheMovingLayer() throws {
        let scene = PlayFixtures.androidScreenshot(at: 0.1944)
        let theme = AppTheme.starTrail
        let clock = FrameClock()
        clock.onFrame = { _ in true }
        clock.start()
        let layout = PlayLayout.fit(surfaceWidth: 874, surfaceHeight: 393)
        let host = NSHostingView(
            rootView: PlayLayers(renderer: PlayRenderer(theme: theme, background: nil, font: nil), scene: scene, clock: clock, layout: layout))
        host.frame = CGRect(x: 0, y: 0, width: 874, height: 393)

        func judgeLineIsAt(_ ms: Double) throws -> Bool {
            host.layoutSubtreeIfNeeded()
            let bitmap = try #require(host.bitmapImageRepForCachingDisplay(in: host.bounds))
            host.cacheDisplay(in: host.bounds, to: bitmap)
            let image = try #require(bitmap.cgImage)
            let scale = Double(image.width) / 874
            return Pixels(image).luminance(Int(120 * scale), Int(Double(layout.py(scene.game.sweep.yAt(ms))) * scale)) > 200
        }

        let first = scene.displayMs
        #expect(try judgeLineIsAt(first))
        scene.displayMs = first + 400
        #expect(try judgeLineIsAt(first))
        clock.step(presentNanos: 1)
        #expect(try judgeLineIsAt(first + 400))
        #expect(try !judgeLineIsAt(first))
    }
}
