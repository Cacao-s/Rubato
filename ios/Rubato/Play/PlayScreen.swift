import RubatoCore
import RubatoKit
import RubatoRender
import SwiftUI

struct PlayScreen: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.layout) private var layout
    @StateObject private var stage = PlayStage()
    @ObservedObject var controller: PlayController
    let picture: PlayPicture?
    let onCalibrate: () -> Void
    let onExit: () -> Void

    var body: some View {
        ZStack {
            PlaySurface(renderer: stage.renderer(theme, picture), scene: controller.scene, clock: stage.clock, touch: touch)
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
    private func corner(_ play: PlayLayout) -> some View {
        if controller.isTrial {
            Button(tr(.s5_trial_end), action: leave)
                .buttonStyle(.themed(.secondary))
                .background(theme.floating, in: Capsule())
                .padding(.top, min(6, CGFloat(play.screenY(Geometry.topBand)) - layout.scaled(44)))
                .keyboardShortcut(.cancelAction)
                .accessibilityIdentifier("s5.endTrial")
        } else {
            Button { controller.pause() } label: {
                Label(tr(.s5_pause), systemImage: "pause.fill").font(.system(size: max(CGFloat(play.size(0.05)), 20)))
            }
            .buttonStyle(.bareIcon(height: pauseHeight(play)))
            .keyboardShortcut(.cancelAction)
            .accessibilityIdentifier("s5.pause")
        }
    }

    private func pauseHeight(_ play: PlayLayout) -> CGFloat {
        let firstNoteTop = CGFloat(play.screenY(Geometry.yTop - Geometry.noteRadius))
        return min(max(firstNoteTop, 36), layout.scaled(44))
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

    func renderer(_ theme: ThemeColors, _ picture: PlayPicture?) -> PlayRenderer {
        if let renderer, renderer.theme == theme { return renderer }
        let next = PlayRenderer(
            theme: theme, background: picture == nil ? BackgroundImages.image(theme) : nil, picture: picture, font: ThemeFonts.themeFont(theme))
        renderer = next
        return next
    }

    func connect(_ controller: PlayController) {
        clock.onFrame = { [weak controller] in controller?.renderFrame(presentNanos: $0) ?? false }
        controller.onRenderNeeded = { [weak clock] in clock?.wake() }
    }
}

/// Holds one control in the top left corner of the screen, away from the notes.
private struct PlayCorner<Content: View>: View {
    @ViewBuilder let content: (PlayLayout) -> Content

    var body: some View {
        GeometryReader { proxy in
            let safe = proxy.safeAreaInsets
            let play = PlayLayout.fit(
                surfaceWidth: Int(proxy.size.width + safe.leading + safe.trailing), surfaceHeight: Int(proxy.size.height + safe.top + safe.bottom))
            content(play)
                .offset(x: max(8, safe.leading, windowControls(proxy)) - safe.leading, y: -safe.top)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
    }

    private func windowControls(_ proxy: GeometryProxy) -> CGFloat {
        guard #available(iOS 26, *), UIDevice.current.userInterfaceIdiom == .pad else { return 0 }
        return proxy.containerCornerInsets.topLeading.width
    }
}
