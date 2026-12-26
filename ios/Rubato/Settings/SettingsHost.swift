import RubatoKit
import SwiftUI

struct SettingsHost: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var page: SettingsPage?
    @State private var trail = ScreenTrail<SettingsPage?>()
    @ObservedObject var model: AppModel
    let entry: SettingsPage?
    let onExit: () -> Void

    init(model: AppModel, entry: SettingsPage?, onExit: @escaping () -> Void) {
        self.model = model
        self.entry = entry
        self.onExit = onExit
        _page = State(initialValue: entry)
    }

    var body: some View {
        let _ = trail.follow(page) { _, to in to == nil ? -1 : 1 }
        ZStack {
            content
                .id(page)
                .transition(.screen(trail, still: reduceMotion))
        }
        .animation(.screen, value: page)
    }

    @ViewBuilder
    private var content: some View {
        switch page {
        case nil:
            SettingsView(
                settings: model.settingsState, onOpen: { page = $0 }, onRestoreDemo: model.canRestoreDemo ? { model.restoreDemoSong() } : nil, onBack: onExit)
        case .background: BackgroundScreen(background: model.background, settings: model.settingsState, onBack: back)
        case .calibrate: CalibrationScreen(model: model, fromStart: false, onDone: back, onSkip: nil)
        case .touchTest: TouchTestScreen(settings: model.settingsState, onDone: back)
        case .backup: BackupScreen(backup: model.backup, onBack: back)
        case .about: AboutView(licenses: model.licenses, version: model.appVersion, onBack: back)
        case .howTo:
            HowToPlayView(
                confirmLabel: tr(.how_to_confirm),
                onConfirm: {
                    model.settingsState.markTutorialSeen()
                    back()
                }, onBack: back)
        }
    }

    private func back() {
        if entry != nil { onExit() } else { page = nil }
    }
}
