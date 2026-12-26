import RubatoCore
import RubatoKit
import RubatoRender
import SwiftUI

enum SettingsPage: Hashable {
    case background, calibrate, touchTest, backup, howTo, about
}

struct SettingsView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @ObservedObject private var localizer = Localizer.shared
    @ObservedObject var settings: SettingsState
    let onOpen: (SettingsPage) -> Void
    var onRestoreDemo: (() -> Void)?
    let onBack: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 20 : 6) {
            PageHeader(tr(.settings_title), id: "s9", onBack: onBack)
            FadingScroll {
                TwoColumns {
                    VStack(alignment: .leading, spacing: 8) {
                        GroupTitle(tr(.settings_game_title))
                        PanelGroup { game }
                    }
                } trailing: {
                    VStack(alignment: .leading, spacing: 8) {
                        GroupTitle(tr(.settings_device_title))
                        PanelGroup { device }
                        PanelGroup { pages }.padding(.top, 14)
                    }
                }
                .padding(.bottom, 12)
            }
        }
        .pagePadding()
        .padding(.bottom, -layout.pageBottom)
        .animation(.easeOut(duration: 0.2), value: onRestoreDemo == nil)
        .onAppear { settings.refreshOutput() }
        .onChange(of: settings.game.uiSound) { if $0 { UiSound.result.play() } }
    }

    @ViewBuilder
    private var game: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(tr(.settings_language)).type(.body).foregroundStyle(theme.text)
            ChoiceStrip(
                options: [
                    .init(value: .system, title: tr(.language_system), id: "s9.language.system"),
                    .init(value: .zhHant, title: tr(.language_zh_hant), id: "s9.language.zhHant"),
                    .init(value: .en, title: tr(.language_en), id: "s9.language.en"),
                ], selection: settings.game.language, onSelect: settings.setLanguage)
        }
        .padding(.vertical, 12)
        Hairline()
        VStack(alignment: .leading, spacing: 8) {
            Text(tr(.settings_theme)).type(.body).foregroundStyle(theme.text)
            HStack(spacing: 14) {
                ForEach(AppThemes.all) { option in
                    ThemeCard(option: option, name: tr(option.name), selected: option.id == settings.theme.id) { settings.setTheme(option.id) }
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.vertical, 12)
        Hairline()
        DisclosureRow(title: tr(.settings_background), detail: tr(settings.game.background.on ? .background_own : .background_theme), id: "s9.background") {
            onOpen(.background)
        }
        Hairline()
        VStack(alignment: .leading, spacing: 8) {
            Text(tr(.settings_speed)).type(.body).foregroundStyle(theme.text)
            ChoiceStrip(
                options: PlaySpeed.allCases.map { .init(value: $0, title: speedText($0), id: "s9.speed.\($0.rawValue)") }, selection: settings.game.speed,
                onSelect: settings.setSpeed)
        }
        .padding(.vertical, 12)
        Hairline()
        toggle(.settings_hit_sound, id: "s9.hitSound", isOn: Binding { settings.game.hitSound } set: { settings.setHitSound($0) })
        Hairline()
        toggle(
            .settings_hit_sound_bluetooth, id: "s9.hitSoundBluetooth",
            isOn: Binding { settings.game.hitSoundBluetooth } set: { settings.setHitSoundBluetooth($0) })
        if settings.canVibrate {
            Hairline()
            toggle(.settings_haptic, id: "s9.haptic", isOn: Binding { settings.game.haptic } set: { settings.setHaptic($0) })
        }
        Hairline()
        toggle(.settings_ui_sound, id: "s9.uiSound", isOn: Binding { settings.game.uiSound } set: { settings.setUiSound($0) })
    }

    private func toggle(_ title: StringKey, id: String, isOn: Binding<Bool>) -> some View {
        Toggle(isOn: isOn) {
            Text(tr(title)).type(.body).foregroundStyle(theme.text).fixedSize(horizontal: false, vertical: true)
        }
        .tint(theme.tint)
        .padding(.vertical, 6)
        .frame(minHeight: layout.scaled(48))
        .accessibilityIdentifier(id)
    }

    @ViewBuilder
    private var device: some View {
        DisclosureRow(title: tr(.settings_calibration), detail: calibration, id: "s9.calibrate", enabled: settings.output != nil) { onOpen(.calibrate) }
        Hairline()
        DisclosureRow(title: tr(.settings_touch), detail: settings.touchMax.map { tr(.touch_value, $0) } ?? tr(.touch_none), id: "s9.touchTest") { onOpen(.touchTest) }
        if settings.showsRefreshChoice {
            Hairline()
            VStack(alignment: .leading, spacing: 8) {
                Text(tr(.settings_refresh)).type(.body).foregroundStyle(theme.text)
                ChoiceStrip(
                    options: [
                        .init(value: .max, title: tr(.refresh_max, Int(settings.maxRefreshRate.rounded())), id: "s9.refresh.max"),
                        .init(value: .saver, title: tr(.refresh_saver), id: "s9.refresh.saver"),
                    ], selection: settings.refresh, onSelect: settings.chooseRefresh)
            }
            .padding(.vertical, 12)
        }
    }

    private var calibration: String {
        guard let output = settings.output, let entry = settings.calibrationEntry(output) else {
            return tr(.calibration_none, outputLabel(settings.output))
        }
        return tr(.calibration_value, outputLabel(output), formatOffset(entry.offsetMs))
    }

    @ViewBuilder
    private var pages: some View {
        DisclosureRow(title: tr(.settings_backup), id: "s9.backup") { onOpen(.backup) }
        if let onRestoreDemo {
            Hairline()
            ActionRow(title: tr(.settings_restore_demo), systemImage: "arrow.counterclockwise", id: "s9.restoreDemo", action: onRestoreDemo)
        }
        Hairline()
        DisclosureRow(title: tr(.settings_how_to_play), id: "s9.howTo") { onOpen(.howTo) }
        Hairline()
        DisclosureRow(title: tr(.settings_about), id: "s9.about") { onOpen(.about) }
    }
}

private struct ThemeCard: View {
    @Environment(\.appTheme) private var theme
    let option: ThemeOption
    let name: String
    let selected: Bool
    let onSelect: () -> Void

    var body: some View {
        Button(action: onSelect) {
            VStack(alignment: .leading, spacing: 6) {
                ThemeThumbnail(colors: option.colors)
                    .aspectRatio(16 / 9, contentMode: .fit)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(theme.imageOutline, lineWidth: 1))
                    .padding(4)
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(selected ? theme.tint : .clear, lineWidth: 2.5))
                HStack(spacing: 5) {
                    Text(name).foregroundStyle(theme.text)
                    if selected { Image(systemName: "checkmark").foregroundStyle(theme.tint).accessibilityHidden(true) }
                }
                .type(.secondary, weight: selected ? .semibold : .regular)
                .padding(.leading, 5)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .frame(maxWidth: 220)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
        .accessibilityIdentifier("s9.theme.\(option.id)")
    }
}

private struct ThemeThumbnail: View {
    let colors: ThemeColors

    var body: some View {
        let renderer = PlayRenderer(theme: colors, background: BackgroundImages.thumbnail(colors), font: nil)
        Canvas { context, size in
            let layout = PlayLayout.fit(surfaceWidth: Int(size.width.rounded(.up)), surfaceHeight: Int(size.height.rounded(.up)))
            renderer.drawBackdrop(&context, layout: layout, sweep: PlayBackdrop.sweep)
            let radius = size.height * 0.1
            let painter = NoteSamplePainter(theme: colors, radius: radius)
            let judgeY = size.height * 0.36
            painter.judgeLine(&context, y: judgeY, width: size.width)
            painter.tap(&context, at: CGPoint(x: size.width * 0.22, y: judgeY))
            painter.hold(&context, at: CGPoint(x: size.width * 0.46, y: judgeY), length: size.height * 0.4)
            painter.line(&context, through: [CGPoint(x: size.width * 0.68, y: judgeY), CGPoint(x: size.width * 0.84, y: size.height * 0.76)])
        }
    }
}
