import RubatoKit
import RubatoRender
import SwiftUI

struct RootView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var trail = ScreenTrail<Screen>()
    @State private var settingsPage: SettingsPage?
    @ObservedObject private var localizer = Localizer.shared
    @ObservedObject var model: AppModel

    var body: some View {
        let screen = model.screen
        let _ = trail.follow(screen, direction: Screen.direction)
        ThemedRoot(theme: model.theme) {
            content(screen)
                .id(ScreenKey(screen: screen, language: screen == .appSettings ? nil : localizer.language))
                .transition(.screen(trail, still: reduceMotion))
                .accessibilityHidden(dialogOpen)
                .environment(\.swipesBack, !dialogOpen)
            dialogs
            if screen != .play && screen != .edit {
                NoticeOverlay(notice: model.message, aboveActions: screen == .games, onDismiss: model.dismissMessage)
            }
        }
        .animation(.screen, value: screen)
        .animation(.easeOut(duration: 0.2), value: dialogOpen)
        .environment(\.locale, localizer.locale)
        .environment(\.loadCover, CoverLoader(model))
        .hidesHomeIndicator(screen == .play)
        .onReceive(model.settingsState.$game) { UiSound.enabled = $0.uiSound }
    }

    private struct ScreenKey: Hashable {
        let screen: Screen
        let language: AppLanguage?
    }

    private var dialogOpen: Bool { model.sharing != nil || model.mismatchPrompt != nil }

    @ViewBuilder
    private func content(_ screen: Screen) -> some View {
        switch screen {
        case .games:
            GamesScreen(model: model) { page in
                settingsPage = page
                model.go(.appSettings)
            }
        case .songPick: SongPickScreen(model: model)
        case .importLevel: ImportScreen(model: model)
        case .range: RangeScreen(model: model)
        case .generate: GenerateScreen(model: model)
        case .prepare: PrepareScreen(model: model)
        case .howTo: HowToPlayView(confirmLabel: tr(.how_to_confirm_start), onConfirm: model.tutorialDone) { model.go(.games) }
        case .calibrate:
            CalibrationScreen(model: model, fromStart: model.play == nil, onDone: model.leaveCalibration, onSkip: model.play == nil ? { skipCalibration() } : nil)
        case .touchTest: TouchTestScreen(settings: model.settingsState, onDone: model.backToPrepare)
        case .play: Held(model.play) { PlayScreen(controller: $0, picture: model.background.picture, onCalibrate: { model.go(.calibrate) }, onExit: model.exitPlay) }
        case .result: ResultScreen(model: model)
        case .appSettings: SettingsHost(model: model, entry: settingsPage) { model.go(.games) }
        case .records: RecordsScreen(model: model)
        case .edit: Held(model.editor) { EditorScreen(controller: $0) }
        }
    }

    private func skipCalibration() {
        model.skipCalibration()
        if model.screen == .calibrate { model.backToPrepare() }
    }

    @ViewBuilder
    private var dialogs: some View {
        if let game = model.sharing {
            ShareLevelDialog(model: model, game: game).dialogTransition(reduceMotion)
        }
        if let prompt = model.mismatchPrompt {
            MismatchDialog(
                mismatch: prompt.mismatch, levelTitle: prompt.old.title, levelMs: prompt.old.durationMs, pickedTitle: prompt.info.tagTitle,
                pickedMs: prompt.info.durationMs, onUse: model.confirmMismatch, onOther: model.cancelMismatch
            )
            .dialogTransition(reduceMotion)
        }
    }
}

extension View {
    @ViewBuilder
    func hidesHomeIndicator(_ hidden: Bool) -> some View {
        if #available(iOS 16, *) { persistentSystemOverlays(hidden ? .hidden : .automatic) } else { self }
    }

    @ViewBuilder
    func defersEdgeGestures(_ active: Bool) -> some View {
        if #available(iOS 16, *) { defersSystemGestures(on: active ? .all : []) } else { self }
    }
}

struct StorageFailureView: View {
    let onRetry: () -> Void

    var body: some View {
        ThemedRoot(theme: AppTheme.starTrail) {
            GamesView(games: [], missing: [], selectedId: nil, sort: .played, loaded: false, failed: true, busy: false, actions: GamesActions(retry: onRetry))
        }
    }
}
