import RubatoKit
import RubatoRender
import SwiftUI

struct HowToPlayView: View {
    private enum Sample { case tap, hold, line }

    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let confirmLabel: String
    let onConfirm: () -> Void
    let onBack: (() -> Void)?

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            PageHeader(tr(.how_to_title), id: "s15", onBack: onBack)
            if layout.roomy { Spacer(minLength: 0).layoutPriority(-1) }
            FadingScroll(hugs: layout.roomy) {
                VStack(alignment: .leading, spacing: 14) {
                    Text(tr(.how_to_judge_line)).type(.body).foregroundStyle(theme.text)
                    samples
                    Text(tr(.how_to_miss)).type(.secondary).foregroundStyle(theme.secondaryText)
                }
            }
            if layout.roomy { Spacer(minLength: 0).layoutPriority(-1) }
            HStack {
                Spacer()
                Button(confirmLabel, action: onConfirm)
                    .buttonStyle(.themed(.primary))
                    .accessibilityIdentifier("s15.confirm")
            }
        }
        .pagePadding()
    }

    @ViewBuilder
    private var samples: some View {
        if layout.stacked {
            VStack(alignment: .leading, spacing: 20) { columns }
        } else {
            HStack(alignment: .top, spacing: 16) { columns }
        }
    }

    @ViewBuilder
    private var columns: some View {
        column(.tap, .how_to_tap_title, .how_to_tap_body)
        column(.hold, .how_to_hold_title, .how_to_hold_body)
        column(.line, .how_to_line_title, .how_to_line_body)
    }

    private func column(_ sample: Sample, _ title: StringKey, _ body: StringKey) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Canvas { context, size in draw(sample, &context, size) }
                .frame(height: layout.stacked ? 120 : layout.roomy ? 200 : 84)
                .background(LinearGradient(colors: [theme.bgTop.color, theme.bgBottom.color], startPoint: .top, endPoint: .bottom))
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(theme.hairline, lineWidth: 1))
                .accessibilityHidden(true)
            Text(tr(title)).type(.heading).foregroundStyle(theme.text).padding(.top, 2)
            Text(tr(body)).type(.secondary).foregroundStyle(theme.secondaryText).fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .combine)
    }

    private func draw(_ sample: Sample, _ context: inout GraphicsContext, _ size: CGSize) {
        let radius = min(size.height * 0.11, 17)
        let judgeY = size.height * 0.3
        let painter = NoteSamplePainter(theme: theme, radius: radius)
        painter.judgeLine(&context, y: judgeY, width: size.width)
        var arrow = Path()
        let tip = CGPoint(x: size.width - radius * 1.8, y: judgeY - radius * 1.1)
        arrow.move(to: CGPoint(x: tip.x - radius * 0.7, y: tip.y - radius * 0.7))
        arrow.addLine(to: tip)
        arrow.addLine(to: CGPoint(x: tip.x + radius * 0.7, y: tip.y - radius * 0.7))
        context.stroke(arrow, with: .color(theme.judgeLine.color), style: StrokeStyle(lineWidth: 2.5, lineCap: .round, lineJoin: .round))
        switch sample {
        case .tap: painter.tap(&context, at: CGPoint(x: size.width / 2, y: judgeY))
        case .hold: painter.hold(&context, at: CGPoint(x: size.width / 2, y: judgeY), length: size.height * 0.52)
        case .line:
            painter.line(
                &context,
                through: [
                    CGPoint(x: size.width * 0.34, y: judgeY), CGPoint(x: size.width * 0.5, y: size.height * 0.56),
                    CGPoint(x: size.width * 0.64, y: size.height * 0.82),
                ])
        }
    }
}
