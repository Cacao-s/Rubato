import RubatoKit
import RubatoRender
import SwiftUI

enum SongPickContent: Equatable {
    case explain
    case denied
    case loading
    case noSongs
    case rows([SongListing.Row])
}

struct SongPickView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @FocusState private var searching: Bool
    let mode: PickMode
    let content: SongPickContent
    let busy: Bool
    @Binding var query: String
    let onAllow: () -> Void
    let onOpenSettings: () -> Void
    let onPickFile: () -> Void
    let onPick: (DeviceSong) -> Void
    let onBack: () -> Void

    private var searchable: Bool {
        if case .rows = content { return true }
        return false
    }

    var body: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 20 : 8) {
            PageHeader(title, id: "s2", onBack: onBack) {
                if busy { ProgressView().tint(theme.tint).padding(.trailing, 8) }
                if searchable {
                    Button(action: onPickFile) { Label(tr(.s2_pick_file), systemImage: "folder") }
                        .buttonStyle(.adaptive(iconOnly: layout.stacked))
                        .disabled(busy)
                        .accessibilityIdentifier("s2.pickFile")
                }
            }
            switch content {
            case .explain:
                message(.s2_permission_explain, symbol: "music.note.list") {
                    Button(tr(.s2_permission_continue), action: onAllow).buttonStyle(.themed(.primary)).accessibilityIdentifier("s2.allow")
                    pickFile
                }
            case .denied:
                message(.s2_permission_denied, symbol: "lock.fill") {
                    Button(tr(.s2_open_settings), action: onOpenSettings).buttonStyle(.themed(.primary)).accessibilityIdentifier("s2.openSettings")
                    pickFile
                }
            case .noSongs:
                message(.s2_no_mp3, symbol: "music.note") {
                    Button(tr(.s2_pick_file_short), action: onPickFile)
                        .buttonStyle(.themed(.primary))
                        .disabled(busy)
                        .accessibilityIdentifier("s2.pickFile")
                }
            case .loading:
                ProgressView().tint(theme.tint).frame(maxWidth: .infinity, maxHeight: .infinity)
            case .rows(let rows):
                searchField
                list(rows)
            }
        }
        .pagePadding()
    }

    private var title: String {
        switch mode {
        case .newGame: tr(.s2_title_new)
        case .reassign(_, let label): tr(.s2_title_reassign, label.displayTitle())
        case .importFind(let label): tr(.s2_title_import, label.displayTitle(), clock(label.durationMs))
        }
    }

    private var pickFile: some View {
        Button(tr(.s2_pick_file_short), action: onPickFile)
            .buttonStyle(.themed(.secondary))
            .disabled(busy)
            .accessibilityIdentifier("s2.pickFile")
    }

    private func message(_ text: StringKey, symbol: String, @ViewBuilder actions: () -> some View) -> some View {
        VStack(spacing: 20) {
            Image(systemName: symbol).font(.system(size: 34 * layout.scale)).foregroundStyle(theme.tint).accessibilityHidden(true)
            Text(tr(text))
                .type(.body)
                .foregroundStyle(theme.text)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 460 * layout.scale)
                .fixedSize(horizontal: false, vertical: true)
            Fitting(alignment: .center) {
                HStack(spacing: 12) { actions() }
            } narrow: {
                VStack(spacing: 10) { actions() }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(.bottom, layout.roomy ? 80 : 12)
    }

    private var searchField: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").foregroundStyle(theme.secondaryText).accessibilityHidden(true)
            TextField(text: $query, prompt: Text(tr(.s2_search_hint)).foregroundColor(theme.secondaryText)) { Text(tr(.s2_search_hint)) }
                .foregroundStyle(theme.text)
                .autocorrectionDisabled()
                .submitLabel(.search)
                .focused($searching)
                .accessibilityIdentifier("s2.search")
            if !query.isEmpty {
                Button { query = "" } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(theme.secondaryText)
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .padding(.trailing, -12)
                .accessibilityLabel(tr(.s2_search_clear))
                .accessibilityIdentifier("s2.clear")
            }
        }
        .type(.body)
        .padding(.horizontal, 14)
        .frame(minHeight: layout.scaled(44))
        .background(theme.control, in: Capsule())
        .contentShape(Capsule())
        .onTapGesture { searching = true }
    }

    @ViewBuilder
    private func list(_ rows: [SongListing.Row]) -> some View {
        if rows.isEmpty {
            Text(tr(.s2_no_result))
                .type(.body)
                .foregroundStyle(theme.secondaryText)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 2) {
                    ForEach(rows) { row in
                        SongRow(row: row) { onPick(row.song) }.disabled(busy)
                    }
                    Text(tr(.s2_only_mp3))
                        .type(.secondary)
                        .foregroundStyle(theme.secondaryText)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 12)
                }
                .background(ScrollTuning(dismissesKeyboard: true))
            }
            .bottomFade()
            .accessibilityIdentifier("s2.list")
        }
    }
}

private struct SongRow: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let row: SongListing.Row
    let onPick: () -> Void

    var body: some View {
        Button(action: onPick) {
            HStack(spacing: 12) {
                CoverImage(row.song.uri, size: 44)
                VStack(alignment: .leading, spacing: 2) {
                    Text(row.song.displayTitle.isEmpty ? tr(.common_untitled) : row.song.displayTitle)
                        .type(.body, weight: .medium)
                        .foregroundStyle(theme.text)
                        .lineLimit(2)
                    if let artist = row.song.artist { Text(artist).type(.secondary).foregroundStyle(theme.secondaryText).lineLimit(1) }
                    if layout.stacked { facts }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if !layout.stacked { facts }
            }
            .padding(8)
        }
        .buttonStyle(PressableRowStyle())
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("s2.song.\(row.song.uri)")
    }

    private var facts: some View {
        HStack(spacing: 14) {
            if row.maybe { Text(tr(.s2_maybe)).foregroundStyle(theme.tint) }
            if row.created { Text(tr(.s2_created)).foregroundStyle(theme.secondaryText) }
            Text(clock(row.song.durationMs)).monospacedDigit().foregroundStyle(theme.secondaryText)
        }
        .type(.secondary)
        .fixedSize()
    }
}
