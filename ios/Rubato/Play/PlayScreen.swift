import RubatoCore
import RubatoKit
import RubatoRender
import SwiftUI

struct PlayScreen: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @StateObject private var stage = PlayStage()
    @ObservedObject var controller: PlayController
    let onCalibrate: () -> Void
    let onExit: () -> Void

    var body: some View {
        ZStack {
            PlaySurface(renderer: stage.renderer(theme), scene: controller.scene, clock: stage.clock, touch: touch)
                .accessibilityElement()
                .accessibilityLabel(tr(.s5_play_area))
                .accessibilityAddTraits(.allowsDirectInteraction)
                .accessibilityHidden(!playing)
                .accessibilitySortPriority(1)
            ZStack {
                if playing { PlayCorner(content: corner) }
                panel
            }
            .animation(.easeOut(duration: 0.15), value: controller.phase)
        }
        .accessibilityAction(.magicTap, controller.isTrial ? leave : controller.onBack)
        .onAppear(perform: start)
        .onChange(of: controller.phase) { phase in
            if controller.isTrial, case .paused = phase { leave() }
        }
    }

    private var playing: Bool { controller.phase == .playing }

    private var touch: TouchHandler {
        TouchHandler(judgeTimeMs: controller.judgeTime, onTouch: controller.onTouch, onCancel: controller.onTouchCancelled)
    }

    private func start() {
        stage.connect(controller)
        controller.setSceneLabels(difficulty: tr(.common_difficulty, controller.song.difficulty), silentLabel: tr(.s5_silent))
        controller.scene.trialLabel = controller.isTrial ? tr(.s5_trial) : nil
        if controller.phase == .loading { controller.start() }
    }

    private func leave() {
        guard controller.phase != .finished else { return }
        controller.pause()
        controller.quit()
        onExit()
    }

    @ViewBuilder
    private func corner(_ playHeight: CGFloat) -> some View {
        if controller.isTrial {
            Button(tr(.s5_trial_end), action: leave)
                .buttonStyle(.themed(.secondary))
                .background(theme.floating, in: Capsule())
                .keyboardShortcut(.cancelAction)
                .accessibilityIdentifier("s5.endTrial")
        } else {
            Button { controller.pause() } label: {
                Label(tr(.s5_pause), systemImage: "pause.fill").font(.system(size: max(playHeight * 0.05, 20)))
            }
            .buttonStyle(.bareIcon)
            .keyboardShortcut(.cancelAction)
            .accessibilityIdentifier("s5.pause")
        }
    }

    @ViewBuilder
    private var panel: some View {
        switch controller.phase {
        case .paused(let reason, let notice) where !controller.isTrial:
            PauseMenu(
                controller: controller, reason: reason, notice: notice, uncalibrated: controller.uncalibrated, onCalibrate: onCalibrate, onEnd: leave
            )
                .dialogTransition(reduceMotion)
        case .blocked(let notice):
            BlockedPanel(
                text: notice.text(), endLabel: tr(controller.isTrial ? .s5_trial_end : .s5_end), onRetry: controller.restart, onEnd: leave
            )
            .dialogTransition(reduceMotion)
        default: EmptyView()
        }
    }
}

@MainActor
private final class PlayStage: ObservableObject {
    let clock = FrameClock()
    private var renderer: PlayRenderer?

    func renderer(_ theme: ThemeColors) -> PlayRenderer {
        if let renderer, renderer.theme == theme { return renderer }
        let next = PlayRenderer(theme: theme, background: BackgroundImages.image(theme), font: ThemeFonts.themeFont(theme))
        renderer = next
        return next
    }

    func connect(_ controller: PlayController) {
        clock.onFrame = { [weak controller] in controller?.renderFrame(presentNanos: $0) ?? false }
        controller.onRenderNeeded = { [weak clock] in clock?.wake() }
    }
}

/// Holds one control in the corner of the play area that notes stay out of.
private struct PlayCorner<Content: View>: View {
    @Environment(\.layout) private var metrics
    private let margin = CGSize(width: 8, height: 6)
    @ViewBuilder let content: (_ playHeight: CGFloat) -> Content

    var body: some View {
        GeometryReader { proxy in
            let safe = proxy.safeAreaInsets
            let play = PlayLayout.fit(
                surfaceWidth: Int(proxy.size.width + safe.leading + safe.trailing), surfaceHeight: Int(proxy.size.height + safe.top + safe.bottom))
            content(CGFloat(play.height)).offset(offset(proxy, play)).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
    }

    private func offset(_ proxy: GeometryProxy, _ play: PlayLayout) -> CGSize {
        let safe = proxy.safeAreaInsets
        let clearHeight = CGFloat(play.height) * Geometry.topBand
        let y = CGFloat(play.top) + min(margin.height, clearHeight - metrics.scaled(44))
        let left = max(CGFloat(play.left), safe.leading, windowControls(proxy, above: y))
        return CGSize(width: left - safe.leading + margin.width, height: y - safe.top)
    }

    private func windowControls(_ proxy: GeometryProxy, above y: CGFloat) -> CGFloat {
        guard #available(iOS 26, *), UIDevice.current.userInterfaceIdiom == .pad else { return 0 }
        let corner = proxy.containerCornerInsets.topLeading
        return y < corner.height ? corner.width : 0
    }
}
