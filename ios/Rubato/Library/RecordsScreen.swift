import RubatoKit
import SwiftUI

struct RecordsScreen: View {
    @ObservedObject var model: AppModel

    var body: some View {
        Held(model.records) { records in
            Watching(records) { records in
                RecordsView(
                    title: records.game.displayTitle(), records: records.shown, failed: records.failed, scope: Binding { records.scope } set: { records.scope = $0 },
                    onStart: { model.openPrepare(records.game.id) }, onRetry: { Task { await records.load() } }, onBack: { model.go(.games) })
            }
        }
    }
}
