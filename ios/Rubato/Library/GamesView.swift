import RubatoCore
import RubatoKit
import RubatoRender
import SwiftUI

struct GamesActions {
    var add: () -> Void = {}
    var importLevel: () -> Void = {}
    var restore: () -> Void = {}
    var settings: () -> Void = {}
    var retry: () -> Void = {}
    var sort: (ListSort) -> Void = { _ in }
    var select: (String) -> Void = { _ in }
    var start: (String) -> Void = { _ in }
    var edit: (String) -> Void = { _ in }
    var share: (String) -> Void = { _ in }
    var records: (String) -> Void = { _ in }
    var setSpeed: (String, PlaySpeed?) -> Void = { _, _ in }
    var delete: (String) -> Void = { _ in }
    var reassign: (String) -> Void = { _ in }
}

struct GamesView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.layout) private var layout
    @State private var deleting: GameListItem?
    let games: [GameListItem]
    let missing: Set<String>
    let selectedId: String?
    let sort: ListSort
    let loaded: Bool
    let failed: Bool
    let busy: Bool
    var defaultSpeed = PlaySpeed.normal
    let actions: GamesActions

    private var selected: GameListItem? { games.first { $0.id == selectedId } ?? games.first }

    var body: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 20 : 10) {
            header
            if failed {
                failure
            } else if !loaded {
                ProgressView().tint(theme.tint).frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if games.isEmpty {
                EmptyGamesView(busy: busy, actions: actions)
            } else {
                content
            }
        }
        .pagePadding()
        .alert(
            deleting.map { tr(.s1_delete_title, $0.displayTitle()) } ?? "", isPresented: Binding { deleting != nil } set: { if !$0 { deleting = nil } },
            presenting: deleting
        ) { game in
            Button(tr(.common_cancel), role: .cancel) {}
            Button(tr(.s1_delete), role: .destructive) { actions.delete(game.id) }
        } message: { _ in
            Text(tr(.s1_delete_body))
        }
    }

    private var header: some View {
        HStack(spacing: 8) {
            Text(tr(.app_name))
                .themeType(.large)
                .foregroundStyle(theme.tint)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
                .fixedSize(horizontal: !layout.stacked, vertical: true)
                .offset(y: 26 * theme.fontCenterShift)
                .accessibilityAddTraits(.isHeader)
                .accessibilityIdentifier("s1.title")
            if !games.isEmpty && !layout.stacked { sortMenu.padding(.leading, 8) }
            Spacer(minLength: 8).layoutPriority(-1)
            if busy { ProgressView().tint(theme.tint).padding(.trailing, 4) }
            if !games.isEmpty {
                Button(action: actions.importLevel) { Label(tr(.s12_import), systemImage: "square.and.arrow.down") }
                    .buttonStyle(.adaptive(iconOnly: layout.stacked || (dynamicTypeSize.isAccessibilitySize && !layout.wide)))
                    .accessibilityIdentifier("s1.import")
                Button(action: actions.add) { Label(tr(.s1_add), systemImage: "plus") }
                    .buttonStyle(.themed(.primary))
                    .layoutPriority(1)
                    .disabled(busy)
                    .accessibilityIdentifier("s1.add")
            }
            Button(action: actions.settings) { Label(tr(.settings_title), systemImage: "gearshape.fill") }
                .buttonStyle(.icon)
                .accessibilityIdentifier("s1.settings")
        }
        .frame(minHeight: 44)
    }

    private var sortMenu: some View {
        Menu {
            Picker(tr(.s1_sort_label, tr(sort.label)), selection: Binding { sort } set: { actions.sort($0) }) {
                ForEach(ListSort.allCases, id: \.self) { Text(tr($0.label)).tag($0) }
            }
        } label: {
            HStack(spacing: 5) {
                Text(tr(sort.label)).lineLimit(1)
                Image(systemName: "chevron.up.chevron.down").imageScale(.small)
            }
            .type(.secondary, weight: .medium)
            .foregroundStyle(theme.secondaryText)
            .padding(.horizontal, 10)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .accessibilityLabel(tr(.s1_sort_label, tr(sort.label)))
        .accessibilityIdentifier("s1.sort")
    }

    private var failure: some View {
        VStack(spacing: 16) {
            Text(tr(.s1_load_failed)).type(.heading).foregroundStyle(theme.text)
            Button(tr(.common_retry), action: actions.retry).buttonStyle(.themed(.primary)).accessibilityIdentifier("s1.retry")
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    @ViewBuilder
    private var content: some View {
        if layout.listAboveDetail {
            VStack(alignment: .leading, spacing: 16) {
                VStack(alignment: .leading, spacing: 0) {
                    if layout.stacked { sortMenu.padding(.leading, -2) }
                    list
                }
                detail.fixedSize(horizontal: false, vertical: true)
            }
        } else {
            GeometryReader { proxy in
                HStack(alignment: .top, spacing: layout.columnGap) {
                    list.frame(width: (proxy.size.width - layout.columnGap) * 0.46)
                    detail
                }
            }
        }
    }

    private var list: some View {
        ScrollViewReader { scroll in
            ScrollView {
                LazyVStack(spacing: 4) {
                    ForEach(games) { game in
                        GameRow(game: game, missing: missing.contains(game.id), sharesSong: sharesSong(game), selected: game.id == selected?.id) {
                            actions.select(game.id)
                        }
                        .contentShape(.contextMenuPreview, RoundedRectangle(cornerRadius: 16, style: .continuous))
                        .contextMenu { menu(game) }
                    }
                }
                .padding(.bottom, 20)
                .background(ScrollTuning())
            }
            .bottomFade()
            .onAppear { if let id = selected?.id { scroll.scrollTo(id) } }
        }
        .accessibilityIdentifier("s1.list")
    }

    @ViewBuilder
    private func menu(_ game: GameListItem) -> some View {
        Button(tr(.common_start), systemImage: "play.fill") { actions.start(game.id) }
        Button(tr(.s1_edit), systemImage: "slider.horizontal.3") { actions.edit(game.id) }
        Button(tr(.s12_share), systemImage: "square.and.arrow.up") { actions.share(game.id) }
        Button(tr(.s1_records), systemImage: "clock.arrow.circlepath") { actions.records(game.id) }
        if missing.contains(game.id) {
            Button(tr(.s1_reassign), systemImage: "music.note") { actions.reassign(game.id) }
        }
        Divider()
        Button(tr(.s1_delete), systemImage: "trash", role: .destructive) { deleting = game }
    }

    private func sharesSong(_ game: GameListItem) -> Bool {
        guard let uri = game.song?.uri else { return false }
        return games.contains { $0.id != game.id && $0.song?.uri == uri }
    }

    @ViewBuilder
    private var detail: some View {
        if let selected {
            GameDetailView(game: selected, missing: missing.contains(selected.id), defaultSpeed: defaultSpeed, actions: actions) { deleting = selected }
                .id(selected.id)
        }
    }
}

private struct GameRow: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let game: GameListItem
    let missing: Bool
    let sharesSong: Bool
    let selected: Bool
    let onSelect: () -> Void

    var body: some View {
        Button(action: onSelect) {
            HStack(spacing: 12) {
                CoverImage(game.song?.uri, size: 48)
                VStack(alignment: .leading, spacing: 2) {
                    Text(game.displayTitle())
                        .type(.body, weight: .medium)
                        .foregroundStyle(theme.text)
                    HStack(spacing: 8) {
                        if let artist = game.artist, note == nil { Text(artist).foregroundStyle(theme.secondaryText) }
                        if let note { note.layoutPriority(1) }
                    }
                    .type(.secondary)
                }
                .lineLimit(1)
                .frame(maxWidth: .infinity, alignment: .leading)
                Text(String(game.difficulty))
                    .foregroundStyle(theme.secondaryText)
                    .frame(minWidth: layout.scaled(28), alignment: .trailing)
                    .accessibilityLabel(tr(.common_difficulty, game.difficulty))
                Text(rankText(game.best?.rank))
                    .foregroundStyle(theme.tint)
                    .frame(minWidth: layout.scaled(30), alignment: .leading)
            }
            .themeType(.heading)
            .padding(8)
        }
        .buttonStyle(PressableRowStyle(selected: selected))
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
        .accessibilityIdentifier("s1.game.\(game.id)")
    }

    private var note: Text? {
        if missing { return Text(tr(.s1_note_missing)).foregroundColor(theme.warning) }
        if game.best == nil { return Text(unplayedText(game)).foregroundColor(theme.secondaryText) }
        if sharesSong { return Text(clockRange(game.rangeStartMs, game.rangeEndMs)).monospacedDigit().foregroundColor(theme.secondaryText) }
        return nil
    }
}

@MainActor
private func unplayedText(_ game: GameListItem) -> String { tr(game.bests.isEmpty ? .s1_note_unplayed : .s1_note_unplayed_speed) }

private struct GameDetailView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let game: GameListItem
    let missing: Bool
    let defaultSpeed: PlaySpeed
    let actions: GamesActions
    let onDelete: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 28 : 10) {
            if layout.listAboveDetail {
                info
            } else {
                FadingScroll(hugs: layout.roomy) { info }
            }
            if missing { missingRow }
            if layout.stacked {
                Fitting { buttons } narrow: {
                    VStack(spacing: 8) {
                        HStack(spacing: 8) { others(expand: true) }
                        start
                    }
                }
            } else {
                Fitting { buttons } narrow: {
                    HStack(spacing: 8) {
                        start
                        others(expand: false, iconOnly: true)
                    }
                }
            }
        }
    }

    private var buttons: some View {
        HStack(spacing: 8) {
            start
            others(expand: false)
        }
    }

    private var start: some View {
        Button { actions.start(game.id) } label: { Label(tr(.common_start), systemImage: "play.fill") }
            .buttonStyle(.themed(.primary, expands: true))
            .accessibilityIdentifier("s1.start")
    }

    @ViewBuilder
    private func others(expand: Bool, iconOnly: Bool = false) -> some View {
        if iconOnly {
            Button { actions.edit(game.id) } label: { Label(tr(.s1_edit), systemImage: "slider.horizontal.3") }
                .buttonStyle(.icon)
                .accessibilityIdentifier("s1.edit")
            Button { actions.share(game.id) } label: { Label(tr(.s12_share), systemImage: "square.and.arrow.up") }
                .buttonStyle(.icon)
                .accessibilityIdentifier("s1.share")
        } else {
            Button(tr(.s1_edit)) { actions.edit(game.id) }
                .buttonStyle(.themed(.secondary, expands: expand))
                .accessibilityIdentifier("s1.edit")
            Button(tr(.s12_share)) { actions.share(game.id) }
                .buttonStyle(.themed(.secondary, expands: expand))
                .accessibilityIdentifier("s1.share")
        }
        Button { actions.records(game.id) } label: { Label(tr(.s1_records), systemImage: "clock.arrow.circlepath") }
            .buttonStyle(.icon)
            .accessibilityIdentifier("s1.records")
        Button(role: .destructive, action: onDelete) { Label(tr(.s1_delete), systemImage: "trash") }
            .buttonStyle(.icon)
            .accessibilityIdentifier("s1.delete")
    }

    private var info: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 28 : 14) {
            HStack(alignment: .top, spacing: 16) {
                CoverImage(game.song?.uri, size: layout.wide ? 168 : layout.roomy ? 128 : missing ? 72 : 96)
                VStack(alignment: .leading, spacing: 4) {
                    Text(game.displayTitle())
                        .type(.title)
                        .foregroundStyle(theme.text)
                        .lineLimit(layout.roomy ? 4 : 2)
                        .accessibilityAddTraits(.isHeader)
                    if let artist = game.artist { Text(artist).foregroundStyle(theme.secondaryText).lineLimit(1) }
                    Text(tr(.s1_range, clock(game.rangeStartMs), clock(game.rangeEndMs), clock(game.rangeEndMs - game.rangeStartMs)))
                        .monospacedDigit()
                        .foregroundStyle(theme.secondaryText)
                }
                .type(.body)
            }
            StatRow(items: stats)
            if game.best == nil {
                Text(unplayedText(game)).type(.body).foregroundStyle(theme.secondaryText)
            } else if game.chartChanged {
                Text(tr(.common_chart_changed)).type(.secondary, weight: .medium).foregroundStyle(theme.warning)
            }
        }
    }

    private var stats: [StatRow.Item] {
        var items = [
            StatRow.Item(label: tr(.s1_sort_difficulty), value: String(game.difficulty)),
            StatRow.Item(label: tr(.s1_speed), value: speedText(game.speed), menu: AnyView(speeds), id: "s1.speed"),
        ]
        if let best = game.best {
            items += [
                StatRow.Item(label: tr(.stat_rank), value: rankText(best.rank), tinted: true),
                StatRow.Item(label: tr(.stat_score), value: scoreText(best.score)),
                StatRow.Item(label: tr(.stat_max_combo), value: String(best.maxCombo)),
            ]
        }
        return items
    }

    private var speeds: some View {
        Picker(tr(.s1_speed), selection: Binding { game.ownSpeed } set: { actions.setSpeed(game.id, $0) }) {
            Text(tr(.s1_speed_default, speedText(defaultSpeed))).tag(PlaySpeed?.none)
            ForEach(PlaySpeed.allCases, id: \.self) { Text(speedText($0)).tag(PlaySpeed?.some($0)) }
        }
    }

    private var missingRow: some View {
        Fitting {
            HStack(spacing: 12) {
                WarningLine(tr(.s1_missing_detail))
                Spacer(minLength: 0)
                reassign
            }
        } narrow: {
            VStack(alignment: .leading, spacing: 6) {
                WarningLine(tr(.s1_missing_detail))
                reassign
            }
        }
    }

    private var reassign: some View {
        Button(tr(.s1_reassign)) { actions.reassign(game.id) }
            .buttonStyle(.themed(.secondary))
            .accessibilityIdentifier("s1.reassign")
    }
}

struct StatRow: View {
    struct Item {
        let label: String
        let value: String
        var tinted = false
        var menu: AnyView?
        var id = ""
    }

    @Environment(\.appTheme) private var theme
    let items: [Item]

    var body: some View {
        Fitting { row(items, spacing: 24) } narrow: {
            Fitting { row(items, spacing: 14) } narrow: {
                VStack(alignment: .leading, spacing: 8) {
                    row(Array(items.prefix(2)), spacing: 24)
                    row(Array(items.dropFirst(2)), spacing: 24)
                }
            }
        }
    }

    private func row(_ items: [Item], spacing: CGFloat) -> some View {
        HStack(alignment: .top, spacing: spacing) {
            ForEach(items, id: \.label) { item in
                if let menu = item.menu {
                    Menu { menu } label: { stat(item).contentShape(Rectangle()) }
                        .accessibilityLabel("\(item.label) \(item.value)")
                        .accessibilityIdentifier(item.id)
                } else {
                    stat(item)
                }
            }
        }
    }

    private func stat(_ item: Item) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(item.label).type(.secondary).foregroundStyle(theme.secondaryText)
            HStack(spacing: 4) {
                Text(item.value).themeType(.title).foregroundStyle(item.tinted ? theme.tint : theme.text)
                if item.menu != nil {
                    Image(systemName: "chevron.up.chevron.down").type(.caption, weight: .semibold).foregroundStyle(theme.secondaryText).accessibilityHidden(true)
                }
            }
        }
        .lineLimit(1)
        .fixedSize()
        .accessibilityElement(children: .combine)
    }
}

private struct EmptyGamesView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let busy: Bool
    let actions: GamesActions

    var body: some View {
        VStack(spacing: layout.roomy ? 28 : 12) {
            Spacer(minLength: 0).layoutPriority(-1)
            Canvas { context, size in draw(&context, size) }
                .frame(maxWidth: 560 * layout.scale)
                .frame(minHeight: 30, maxHeight: layout.roomy ? 180 : 84)
                .accessibilityHidden(true)
            VStack(spacing: 6) {
                Text(tr(.s1_empty_title)).type(.large).foregroundStyle(theme.text).accessibilityAddTraits(.isHeader)
                Text(tr(.s1_empty_hint)).type(.body).foregroundStyle(theme.secondaryText)
            }
            .multilineTextAlignment(.center)
            Button(action: actions.add) { Label(tr(.s1_pick_song), systemImage: "plus") }
                .buttonStyle(.themed(.primary))
                .disabled(busy)
                .accessibilityIdentifier("s1.add")
            Spacer(minLength: 0).layoutPriority(-1)
            Fitting(alignment: .center) {
                HStack(spacing: 32) { leads }
            } narrow: {
                VStack(spacing: 0) { leads }
            }
        }
        .frame(maxWidth: .infinity)
    }

    @ViewBuilder
    private var leads: some View {
        lead(.s1_empty_restore_lead, .s13_restore_title, id: "s1.restore", action: actions.restore)
        lead(.s1_empty_import_lead, .s12_import_title, id: "s1.import", action: actions.importLevel)
    }

    private func lead(_ question: StringKey, _ answer: StringKey, id: String, action: @escaping () -> Void) -> some View {
        let question = Text(tr(question)).type(.secondary).foregroundStyle(theme.secondaryText)
        let answer = Button(tr(answer), action: action).buttonStyle(.themed(.plain)).accessibilityIdentifier(id)
        return Fitting(alignment: .center) {
            HStack(spacing: 0) {
                question
                answer
            }
        } narrow: {
            VStack(spacing: 0) {
                question
                answer
            }
        }
    }

    private func draw(_ context: inout GraphicsContext, _ size: CGSize) {
        let radius = min(size.height * 0.15, 20)
        let judgeY = size.height * 0.28
        let painter = NoteSamplePainter(theme: theme, radius: radius)
        painter.judgeLine(&context, y: judgeY, width: size.width)
        painter.tap(&context, at: CGPoint(x: size.width * 0.2, y: judgeY))
        painter.hold(&context, at: CGPoint(x: size.width * 0.46, y: judgeY), length: size.height * 0.6)
        painter.line(
            &context,
            through: [
                CGPoint(x: size.width * 0.68, y: judgeY), CGPoint(x: size.width * 0.75, y: size.height * 0.56),
                CGPoint(x: size.width * 0.82, y: size.height * 0.84),
            ])
    }
}
