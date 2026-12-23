import RubatoCore
import SwiftUI

struct PlayLayers: View {
    let renderer: PlayRenderer
    let scene: PlayScene
    let clock: FrameClock
    let layout: PlayLayout

    var body: some View {
        ZStack(alignment: .top) {
            Backdrop(renderer: renderer, sweep: scene.game.sweep, layout: layout)
            Moving(renderer: renderer, scene: scene, clock: clock, layout: layout)
                .frame(height: layout.playHeight)
                .padding(.top, layout.topEdge)
        }
    }

    private struct Backdrop: View {
        let renderer: PlayRenderer
        let sweep: Sweep
        let layout: PlayLayout
        @Environment(\.displayScale) private var displayScale

        var body: some View {
            renderer.backdrop(layout, sweep: sweep, scale: displayScale)
        }
    }

    private struct Moving: View {
        let renderer: PlayRenderer
        let scene: PlayScene
        @ObservedObject var clock: FrameClock
        let layout: PlayLayout

        var body: some View {
            Canvas { context, _ in
                context.translateBy(x: 0, y: -layout.topEdge)
                renderer.draw(&context, layout: layout, scene: scene)
            }
        }
    }
}

extension PlayLayout {
    static func fit(_ size: CGSize) -> PlayLayout? {
        let width = Int(size.width.rounded())
        let height = Int(size.height.rounded())
        return width > 0 && height > 0 ? .fit(surfaceWidth: width, surfaceHeight: height) : nil
    }
}

#if os(iOS)
extension View {
    @ViewBuilder
    fileprivate func systemGesturesOutOfTheWay() -> some View {
        if #available(iOS 16, *) {
            defersSystemGestures(on: .all).persistentSystemOverlays(.hidden)
        } else {
            self
        }
    }
}

/// The full-screen play area: draws on every frame of `clock`, reports touches, and keeps the screen awake while it is on screen.
/// Put the pause button and dialogs on top of it.
///
/// ```swift
/// PlaySurface(renderer: renderer, scene: scene, clock: clock, touch: handler)
///     .overlay(alignment: .topLeading) { PauseButton() }
/// ```
public struct PlaySurface: View {
    private let renderer: PlayRenderer
    private let scene: PlayScene
    private let clock: FrameClock
    private let touch: TouchHandler

    public init(renderer: PlayRenderer, scene: PlayScene, clock: FrameClock, touch: TouchHandler) {
        self.renderer = renderer
        self.scene = scene
        self.clock = clock
        self.touch = touch
    }

    public var body: some View {
        GeometryReader { proxy in
            if let layout = PlayLayout.fit(proxy.size) {
                ZStack {
                    PlayLayers(renderer: renderer, scene: scene, clock: clock, layout: layout)
                    TouchSurface(layout: layout, handler: touch)
                }
            }
        }
        .ignoresSafeArea()
        .systemGesturesOutOfTheWay()
        .statusBarHidden()
        .onAppear {
            clock.start()
            UIApplication.shared.isIdleTimerDisabled = true
        }
        .onDisappear {
            clock.stop()
            UIApplication.shared.isIdleTimerDisabled = false
        }
    }
}
#endif
