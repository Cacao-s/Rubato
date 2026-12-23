import RubatoCore
import SwiftUI

struct EditorLayers: View {
    let renderer: EditorRenderer
    let scene: EditorScene
    let layout: PlayLayout

    var body: some View {
        ZStack {
            Backdrop(renderer: renderer, sweep: scene.page.sweep, layout: layout)
            Canvas { context, _ in renderer.draw(&context, layout: layout, scene: scene) }
        }
        .clipped()
    }

    private struct Backdrop: View {
        let renderer: EditorRenderer
        let sweep: Sweep
        let layout: PlayLayout

        var body: some View {
            Canvas(opaque: true) { context, _ in renderer.drawBackdrop(&context, layout: layout, sweep: sweep) }
        }
    }
}

#if os(iOS)
/// The editor's play area. Follows one finger and reports it in play-area coordinates with its host time.
///
/// ```swift
/// EditorSurface(renderer: renderer, scene: editor.scene, onLayout: { editor.viewHeight = CGFloat($0.height) }) { action, x, y, hostNanos in
///     editor.touch(action, x, y, hostNanos)
/// }
/// ```
public struct EditorSurface: View {
    private let renderer: EditorRenderer
    private let scene: EditorScene
    private let onLayout: (PlayLayout) -> Void
    private let onTouch: (_ action: TouchAction, _ x: Double, _ y: Double, _ hostNanos: Int64) -> Void

    public init(
        renderer: EditorRenderer, scene: EditorScene, onLayout: @escaping (PlayLayout) -> Void = { _ in },
        onTouch: @escaping (_ action: TouchAction, _ x: Double, _ y: Double, _ hostNanos: Int64) -> Void
    ) {
        self.renderer = renderer
        self.scene = scene
        self.onLayout = onLayout
        self.onTouch = onTouch
    }

    public var body: some View {
        GeometryReader { proxy in
            if let layout = PlayLayout.fit(proxy.size) {
                ZStack {
                    EditorLayers(renderer: renderer, scene: scene, layout: layout)
                    SingleTouchSurface(layout: layout, onTouch: onTouch)
                }
                .onAppear { onLayout(layout) }
                .onChange(of: layout, perform: onLayout)
            }
        }
    }
}
#endif
