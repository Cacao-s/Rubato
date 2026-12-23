import RubatoKit
import SwiftUI

@main
struct RubatoApp: App {
    @Environment(\.scenePhase) private var scenePhase
    @State private var model = try? AppModel.live()

    var body: some Scene {
        WindowGroup {
            content
                .onOpenURL { model?.onLevelFilePicked($0) }
                .onChange(of: scenePhase, perform: follow)
                #if DEBUG
                    .task { await PlayDemo.runIfRequested(model) }
                #endif
        }
    }

    @ViewBuilder
    private var content: some View {
        #if DEBUG
            if GalleryTour.requested {
                GalleryTour(model: model)
            } else if let screen = StoreDemo.screen, let model {
                StoreDemo(screen: screen, model: model)
            } else {
                app
            }
        #else
            app
        #endif
    }

    @ViewBuilder
    private var app: some View {
        if let model {
            RootView(model: model)
        } else {
            StorageFailureView { model = try? AppModel.live() }
        }
    }

    private func follow(_ phase: ScenePhase) {
        switch phase {
        case .active: model?.onHostResumed()
        case .inactive: model?.onHostPaused()
        case .background:
            model?.onHostPaused()
            model?.onHostStopped()
        @unknown default: break
        }
    }
}
