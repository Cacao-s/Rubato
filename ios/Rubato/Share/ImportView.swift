import RubatoKit
import RubatoRender
import SwiftUI

struct ImportView: View {
    struct Level {
        let title: String?
        let artist: String?
        let durationMs: Int64
        let startMs: Int64
        let endMs: Int64
        let difficulty: Int
        let maxSimul: Int
        let tap: Int
        let hold: Int
        let line: Int
    }

    struct Picked {
        let uri: String
        let title: String?
        let durationMs: Int64
        /// Nil while the song is being listened to.
        let verdict: SongVerdict?
    }

    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let level: Level
    let picked: Picked?
    let sameSongTitle: String?
    let imported: Bool
    let busy: Bool
    let onPickSong: () -> Void
    let onImport: (_ withSong: Bool) -> Void
    let onPlay: () -> Void
    let onBack: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: layout.stacked ? 14 : layout.roomy ? 24 : 8) {
            PageHeader(tr(.s12_import_title), id: "s12", onBack: onBack)
            if layout.roomy { Spacer(minLength: 0).layoutPriority(-1) }
            FadingScroll(hugs: layout.roomy) {
                TwoColumns(leadingShare: 0.57) {
                    section(.s12_friend_level) { friend }
                } trailing: {
                    section(.s12_your_song) { yours }
                }
            }
            if layout.roomy { Spacer(minLength: 0).layoutPriority(-1) }
            footer
        }
        .pagePadding()
    }

    private func section(_ title: StringKey, @ViewBuilder content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            GroupTitle(tr(title))
            VStack(alignment: .leading, spacing: 8) { content() }
                .type(.body)
                .foregroundStyle(theme.secondaryText)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(16)
                .background(theme.panel, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
    }

    private var rangeLine: String {
        tr(.s12_range_line, clock(level.startMs), clock(level.endMs), clock(level.endMs - level.startMs), level.difficulty, level.maxSimul)
    }

    @ViewBuilder
    private var friend: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(level.title ?? tr(.s16_no_title)).type(.heading).foregroundStyle(theme.text).lineLimit(2)
            if let artist = level.artist { Text(artist).lineLimit(1) }
            Text(tr(.s12_original_length, clock(level.durationMs))).monospacedDigit()
        }
        Text(unbrokenPhrases(rangeLine))
            .accessibilityLabel(rangeLine)
            .type(.secondary)
            .monospacedDigit()
            .fixedSize(horizontal: false, vertical: true)
        Text(tr(.s12_counts_line, level.tap + level.hold + level.line, level.tap, level.hold, level.line))
            .type(.secondary)
            .monospacedDigit()
            .fixedSize(horizontal: false, vertical: true)
    }

    @ViewBuilder
    private var yours: some View {
        if let picked {
            HStack(spacing: 12) {
                CoverImage(picked.uri, size: 48)
                VStack(alignment: .leading, spacing: 2) {
                    Text(picked.title ?? tr(.s16_no_title)).type(.heading).foregroundStyle(theme.text).lineLimit(3)
                    Fitting {
                        HStack(spacing: 10) { verdict(picked) }
                    } narrow: {
                        VStack(alignment: .leading, spacing: 2) { verdict(picked) }
                    }
                    .type(.secondary)
                }
            }
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("s12.picked")
        } else {
            Text(tr(.s12_not_picked))
        }
        if let sameSongTitle {
            Text(tr(.s12_same_song, sameSongTitle)).type(.secondary).fixedSize(horizontal: false, vertical: true)
        }
        if !imported {
            Button(tr(picked == nil ? .s12_pick_song : .common_other_song), action: onPickSong)
                .buttonStyle(.themed(picked == nil ? .primary : .secondary))
                .disabled(busy)
                .padding(.top, 4)
                .accessibilityIdentifier("s12.pickSong")
        }
    }

    @ViewBuilder
    private func verdict(_ picked: Picked) -> some View {
        Text(clock(picked.durationMs)).monospacedDigit()
        if let verdict = picked.verdict {
            HStack(spacing: 4) {
                Image(systemName: verdict.mismatch == nil ? "checkmark.circle.fill" : "exclamationmark.triangle.fill").accessibilityHidden(true)
                Text(tr(words(verdict))).fixedSize(horizontal: false, vertical: true)
            }
            .foregroundStyle(verdict.mismatch == nil ? theme.tint : theme.warning)
        } else {
            Text(tr(.s12_listening))
        }
    }

    private func words(_ verdict: SongVerdict) -> StringKey {
        switch verdict {
        case .fits(let offset): offset == 0 ? .s12_match_ok : .s12_match_aligned
        case .differs(let mismatch): mismatch.soundDiffers ? .s12_match_sound : .s12_match_differs
        }
    }

    private var footer: some View {
        ButtonRow {
            if imported {
                Button(tr(.common_back_to_games), action: onBack)
                    .buttonStyle(.themed(.secondary, expands: layout.stacked))
                    .accessibilityIdentifier("s12.games")
                Button(action: onPlay) { Label(tr(.common_start), systemImage: "play.fill") }
                    .buttonStyle(.themed(.primary, expands: layout.stacked))
                    .accessibilityIdentifier("s12.play")
            } else {
                Button(tr(.s12_import_later)) { onImport(false) }
                    .buttonStyle(.themed(.secondary, expands: layout.stacked))
                    .disabled(busy)
                    .accessibilityIdentifier("s12.importLater")
                Button(tr(.s12_import_button)) { onImport(true) }
                    .buttonStyle(.themed(.primary, expands: layout.stacked))
                    .disabled(busy || picked?.verdict == nil)
                    .accessibilityIdentifier("s12.import")
            }
        }
    }
}
