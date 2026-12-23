import RubatoKit
import RubatoRender
import SwiftUI

struct RangeSelector: View {
    static let stepMs: Int64 = 1000

    @Environment(\.appTheme) private var theme
    let id: String
    let maxMs: Int64
    let startMs: Int64
    let endMs: Int64
    let waveform: [Float]?
    var enabled = true
    let onChange: (_ startMs: Int64, _ endMs: Int64) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            RangeTrack(id: id, maxMs: maxMs, startMs: startMs, endMs: endMs, waveform: waveform, enabled: enabled, moveStart: moveStart, moveEnd: moveEnd)
            Fitting {
                HStack(spacing: 24) {
                    steppers
                    Spacer(minLength: 0)
                    length
                }
            } narrow: {
                VStack(alignment: .leading, spacing: 8) {
                    steppers
                    length
                }
            }
        }
    }

    @ViewBuilder
    private var steppers: some View {
        StepperControl(label: tr(.s31_start), value: clock(startMs), id: "\(id).start", enabled: enabled) {
            moveStart(startMs + Int64($0) * Self.stepMs)
        }
        StepperControl(label: tr(.s31_end), value: clock(endMs), id: "\(id).end", enabled: enabled) {
            moveEnd(endMs + Int64($0) * Self.stepMs)
        }
    }

    private var length: some View {
        Text(tr(.s31_length, clock(endMs - startMs)))
            .type(.body)
            .monospacedDigit()
            .foregroundStyle(theme.secondaryText)
            .fixedSize()
    }

    private func moveStart(_ ms: Int64) {
        let next = min(max(ms, 0), endMs - Self.stepMs)
        if next != startMs { onChange(next, endMs) }
    }

    private func moveEnd(_ ms: Int64) {
        let next = min(max(ms, startMs + Self.stepMs), maxMs)
        if next != endMs { onChange(startMs, next) }
    }
}

private struct RangeTrack: View {
    private enum Handle { case start, end }

    private struct Grip: Equatable {
        let handle: Handle
        let offset: CGFloat
    }

    private static let inset: CGFloat = 16
    private static let handleWidth: CGFloat = 16
    private static let reach: CGFloat = 34

    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    @State private var grip: Grip?
    @GestureState private var touching = false
    let id: String
    let maxMs: Int64
    let startMs: Int64
    let endMs: Int64
    let waveform: [Float]?
    let enabled: Bool
    let moveStart: (Int64) -> Void
    let moveEnd: (Int64) -> Void

    var body: some View {
        GeometryReader { proxy in
            let width = max(proxy.size.width - 2 * Self.inset, 1)
            Canvas { context, size in draw(&context, size: size, width: width) }
                .contentShape(Rectangle())
                .gesture(drag(width: width), including: enabled ? .all : .none)
                .overlay { handles(width: width, height: proxy.size.height) }
        }
        .frame(minHeight: 56, idealHeight: 120, maxHeight: layout.roomy ? max(220, layout.height * 0.45) : 160)
        .opacity(enabled ? 1 : 0.5)
        .onChange(of: [startMs, endMs]) { _ in if grip != nil { Haptics.selection() } }
        .onChange(of: touching) { touching in if !touching { grip = nil } }
    }

    private func x(_ ms: Int64, _ width: CGFloat) -> CGFloat {
        Self.inset + CGFloat(ms) / CGFloat(max(maxMs, 1)) * width
    }

    private func ms(_ x: CGFloat, _ width: CGFloat) -> Int64 {
        let fraction = min(max((x - Self.inset) / width, 0), 1)
        return Int64((fraction * CGFloat(maxMs) / CGFloat(RangeSelector.stepMs)).rounded()) * RangeSelector.stepMs
    }

    private func drag(width: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .updating($touching) { _, touching, _ in touching = true }
            .onChanged { value in
                let grip = grip ?? newGrip(at: value.startLocation.x, width: width)
                self.grip = grip
                let target = ms(value.location.x + grip.offset, width)
                switch grip.handle {
                case .start: moveStart(target)
                case .end: moveEnd(target)
                }
            }
    }

    private func newGrip(at touch: CGFloat, width: CGFloat) -> Grip {
        let start = x(startMs, width)
        let end = x(endMs, width)
        let handle: Handle = abs(touch - start) <= abs(touch - end) ? .start : .end
        let edge = handle == .start ? start : end
        return Grip(handle: handle, offset: abs(touch - edge) <= Self.reach ? edge - touch : 0)
    }

    private func handles(width: CGFloat, height: CGFloat) -> some View {
        ZStack {
            handle(tr(.s31_start), value: startMs, x: x(startMs, width) - Self.handleWidth / 2, height: height) { moveStart(startMs + $0) }
                .accessibilityIdentifier("\(id).startHandle")
            handle(tr(.s31_end), value: endMs, x: x(endMs, width) + Self.handleWidth / 2, height: height) { moveEnd(endMs + $0) }
                .accessibilityIdentifier("\(id).endHandle")
        }
        .allowsHitTesting(false)
    }

    private func handle(_ label: String, value: Int64, x: CGFloat, height: CGFloat, move: @escaping (Int64) -> Void) -> some View {
        Color.clear
            .frame(width: 44, height: height)
            .accessibilityElement()
            .accessibilityLabel(label)
            .accessibilityValue(clock(value))
            .accessibilityAdjustableAction { direction in
                switch direction {
                case .increment: move(RangeSelector.stepMs)
                case .decrement: move(-RangeSelector.stepMs)
                @unknown default: break
                }
            }
            .position(x: x, y: height / 2)
    }

    private func draw(_ context: inout GraphicsContext, size: CGSize, width: CGFloat) {
        let start = x(startMs, width)
        let end = x(endMs, width)
        let base = CGRect(x: Self.inset - Self.handleWidth, y: 0, width: width + 2 * Self.handleWidth, height: size.height)
        context.fill(Path(roundedRect: base, cornerRadius: 10, style: .continuous), with: .color(theme.panel))
        context.fill(Path(CGRect(x: start, y: 0, width: max(end - start, 0), height: size.height)), with: .color(theme.accent.color(alpha: 0.14)))

        let pitch: CGFloat = 4
        let count = max(Int(width / pitch), 1)
        for index in 0..<count {
            let center = Self.inset + (CGFloat(index) + 0.5) * width / CGFloat(count)
            let half = max(peak(index, of: count) * (size.height - 14) * 0.46, 1)
            let bar = CGRect(x: center - 1.25, y: size.height / 2 - half, width: 2.5, height: half * 2)
            let inside = center >= start && center <= end
            context.fill(Path(roundedRect: bar, cornerRadius: 1.25), with: .color(inside ? theme.tint : theme.subtle.color(alpha: 0.4)))
        }

        var frame = Path(roundedRect: CGRect(x: start - Self.handleWidth, y: 0, width: max(end - start, 0) + 2 * Self.handleWidth, height: size.height), cornerRadius: 10, style: .continuous)
        frame.addRect(CGRect(x: start, y: 3, width: max(end - start, 0), height: size.height - 6))
        context.fill(frame, with: .color(theme.tint), style: FillStyle(eoFill: true))
        for x in [start - Self.handleWidth / 2, end + Self.handleWidth / 2] {
            let mark = CGRect(x: x - 1.25, y: size.height / 2 - 9, width: 2.5, height: 18)
            context.fill(Path(roundedRect: mark, cornerRadius: 1.25), with: .color(theme.onTint))
        }
    }

    private func peak(_ index: Int, of count: Int) -> CGFloat {
        guard let waveform, !waveform.isEmpty else { return 0 }
        let from = index * waveform.count / count
        let to = max((index + 1) * waveform.count / count, from + 1)
        return CGFloat(waveform[from..<min(to, waveform.count)].max() ?? 0)
    }
}
