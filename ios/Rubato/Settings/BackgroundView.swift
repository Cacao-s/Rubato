import RubatoCore
import RubatoKit
import RubatoRender
import SwiftUI

struct BackgroundView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let picture: CGImage?
    let loaded: Bool
    let busy: Bool
    let failed: Bool
    let settings: BackgroundSettings
    let onChange: ((inout BackgroundSettings) -> Void) -> Void
    let onPick: () -> Void
    let onRemove: () -> Void
    let onBack: () -> Void

    private var shown: CGImage? { settings.on ? picture : nil }

    var body: some View {
        VStack(alignment: .leading, spacing: layout.roomy ? 24 : 8) {
            PageHeader(tr(.settings_background), id: "s19", onBack: onBack)
            FadingScroll {
                TwoColumns {
                    preview
                } trailing: {
                    controls.opacity(loaded ? 1 : 0)
                }
                .padding(.bottom, 12)
            }
        }
        .pagePadding()
        .padding(.bottom, -layout.pageBottom)
    }

    private var preview: some View {
        PlayPreview(picture: shown, settings: settings)
            .aspectRatio(min(max(max(layout.width, layout.height) / min(layout.width, layout.height), 4 / 3), 2.2), contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(theme.imageOutline, lineWidth: 1))
            .overlay { if busy { ProgressView().tint(theme.tint).padding(16).background(theme.floating, in: Circle()) } }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(tr(.s19_preview))
            .accessibilityIdentifier("s19.preview")
    }

    private var controls: some View {
        VStack(alignment: .leading, spacing: 14) {
            if picture == nil {
                Text(tr(.s19_intro)).type(.body).foregroundStyle(theme.secondaryText).fixedSize(horizontal: false, vertical: true)
            } else {
                PanelGroup {
                    Toggle(isOn: Binding { settings.on } set: { on in onChange { $0.on = on } }) {
                        Text(tr(.s19_use)).type(.body).foregroundStyle(theme.text).fixedSize(horizontal: false, vertical: true)
                    }
                    .tint(theme.tint)
                    .padding(.vertical, 6)
                    .frame(minHeight: layout.scaled(48))
                    .accessibilityIdentifier("s19.use")
                    Group {
                        Hairline()
                        slider(theme.bright ? .s19_lighten : .s19_darken, settings.dim, in: 0...90, id: "s19.dim") { value in onChange { $0.dim = value } }
                        Hairline()
                        slider(.s19_blur, settings.blur, in: 0...100, id: "s19.blur") { value in onChange { $0.blur = value } }
                    }
                    .opacity(settings.on ? 1 : 0.4)
                    .disabled(!settings.on)
                }
            }
            if failed { WarningLine(tr(.s19_failed)).accessibilityIdentifier("s19.failed") }
            HStack(spacing: 10) {
                Button(action: onPick) { Label(tr(picture == nil ? .s19_pick : .s19_change), systemImage: "photo") }
                    .buttonStyle(.themed(picture == nil ? .primary : .secondary))
                    .accessibilityIdentifier("s19.pick")
                if picture != nil {
                    Button(tr(.s19_remove), action: onRemove).buttonStyle(.themed(.secondary)).accessibilityIdentifier("s19.remove")
                }
            }
            .disabled(busy)
        }
    }

    private func slider(_ title: StringKey, _ value: Int, in range: ClosedRange<Double>, id: String, onChange: @escaping (Int) -> Void) -> some View {
        HStack(spacing: 12) {
            Text(tr(title)).type(.body).foregroundStyle(theme.text).fixedSize()
            Slider(value: Binding { Double(value) } set: { onChange(Int($0.rounded())) }, in: range, step: 5)
                .tint(theme.tint)
                .accessibilityLabel(tr(title))
                .accessibilityValue("\(value)%")
                .accessibilityIdentifier(id)
            Text("\(value)%")
                .type(.secondary)
                .monospacedDigit()
                .foregroundStyle(theme.secondaryText)
                .frame(minWidth: layout.scaled(38), alignment: .trailing)
                .accessibilityHidden(true)
        }
        .padding(.vertical, 6)
        .frame(minHeight: layout.scaled(52))
    }
}

/// How the play screen looks with the picture, at the real size of the notes.
private struct PlayPreview: View {
    @Environment(\.appTheme) private var theme
    let picture: CGImage?
    let settings: BackgroundSettings

    var body: some View {
        GeometryReader { proxy in
            let size = proxy.size
            let play = PlayLayout.fit(surfaceWidth: max(1, Int(size.width.rounded())), surfaceHeight: max(1, Int(size.height.rounded())))
            ZStack {
                if let picture {
                    Image(decorative: picture, scale: 1)
                        .resizable()
                        .scaledToFill()
                        .frame(width: size.width, height: size.height)
                        .blur(radius: CGFloat(settings.blur) / 100 * PlayPicture.maxBlur * max(size.width, size.height * 16 / 9), opaque: true)
                    LinearGradient(colors: [theme.bgTop.color, theme.bgBottom.color], startPoint: .top, endPoint: .bottom).opacity(Double(settings.dim) / 100)
                } else {
                    Canvas { context, _ in
                        PlayRenderer(theme: theme, background: BackgroundImages.image(theme), font: nil).drawBackdrop(&context, layout: play, sweep: PlayBackdrop.sweep)
                    }
                }
                Canvas { context, _ in draw(&context, play, bands: picture != nil) }
            }
            .frame(width: size.width, height: size.height)
            .clipped()
        }
    }

    private func draw(_ context: inout GraphicsContext, _ play: PlayLayout, bands: Bool) {
        func at(_ x: Double, _ y: Double) -> CGPoint { CGPoint(x: CGFloat(play.screenX(x)), y: CGFloat(play.screenY(y))) }
        let width = CGFloat(play.surfaceWidth)
        let judgeY = 0.42
        if bands {
            context.fill(Path(CGRect(x: 0, y: 0, width: width, height: at(0, Geometry.yTop).y)), with: .color(theme.outsideSweep.color))
            let bottom = at(0, Geometry.yBot).y
            context.fill(Path(CGRect(x: 0, y: bottom, width: width, height: CGFloat(play.surfaceHeight) - bottom)), with: .color(theme.outsideSweep.color))
        }
        let painter = NoteSamplePainter(theme: theme, radius: CGFloat(play.size(Geometry.noteRadius)))
        painter.judgeLine(&context, y: at(0, judgeY).y, width: width)
        painter.line(&context, through: [at(0.7, judgeY), at(0.84, 0.72)])
        painter.hold(&context, at: at(0.45, judgeY), length: CGFloat(play.size(0.26)))
        painter.tap(&context, at: at(0.2, judgeY))
        painter.tap(&context, at: at(0.32, 0.66))
        let score = Text("0962340").font(ThemeFonts.font(theme, size: CGFloat(play.size(0.06)))).foregroundColor(theme.text)
        context.draw(score, at: at(0.97, 0.06), anchor: .trailing)
    }
}
