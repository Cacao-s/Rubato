import SwiftUI

/// The editor's timeline: the range's waveform, one tick per note and the playback position. Touching or dragging seeks.
///
/// ```swift
/// EditorTimeline(rangeStartMs: 14_000, rangeEndMs: 38_000, noteTimes: notes.map(\.t), waveform: peaks, timeMs: now) { ms in
///     editor.seek(to: ms)
/// }
/// .frame(height: 56)
/// ```
public struct EditorTimeline: View {
    @Environment(\.appTheme) private var theme

    private let rangeStartMs: Int64
    private let rangeEndMs: Int64
    private let noteTimes: [Int64]
    private let waveform: [Float]?
    private let timeMs: Int64
    private let onSeek: (Int64) -> Void

    public init(
        rangeStartMs: Int64, rangeEndMs: Int64, noteTimes: [Int64], waveform: [Float]?, timeMs: Int64, onSeek: @escaping (Int64) -> Void
    ) {
        self.rangeStartMs = rangeStartMs
        self.rangeEndMs = rangeEndMs
        self.noteTimes = noteTimes
        self.waveform = waveform
        self.timeMs = timeMs
        self.onSeek = onSeek
    }

    static func time(at fraction: Double, rangeStartMs: Int64, rangeEndMs: Int64) -> Int64 {
        rangeStartMs + (Double(rangeEndMs - rangeStartMs) * fraction.clamped(0, 1)).roundToLong()
    }

    public var body: some View {
        GeometryReader { proxy in
            let width = proxy.size.width
            ZStack {
                Track(rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs, noteTimes: noteTimes, waveform: waveform, theme: theme).equatable()
                Canvas { context, size in
                    let x = CGFloat(timeMs - rangeStartMs) / CGFloat(rangeEndMs - rangeStartMs) * size.width
                    context.fill(.rect(x - 0.5, 0, x + 0.5, size.height), theme.accent)
                }
            }
            .contentShape(Rectangle())
            .gesture(DragGesture(minimumDistance: 0).onChanged {
                onSeek(Self.time(at: $0.location.x / width, rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs))
            })
        }
    }

    private struct Track: View, Equatable {
        let rangeStartMs: Int64
        let rangeEndMs: Int64
        let noteTimes: [Int64]
        let waveform: [Float]?
        let theme: ThemeColors

        var body: some View {
            Canvas(opaque: true) { context, size in
                context.fill(Path(CGRect(origin: .zero, size: size)), theme.bgBottom)
                if let waveform, !waveform.isEmpty {
                    let bar = size.width / CGFloat(waveform.count)
                    var bars = Path()
                    for (i, peak) in waveform.enumerated() {
                        let half = CGFloat(peak) * size.height * 0.25
                        bars.addRect(CGRect(x: CGFloat(i) * bar, y: size.height * 0.3 - half, width: bar, height: half * 2 + 0.5))
                    }
                    context.fill(bars, theme.subtle, 0.5)
                }
                var ticks = Path()
                for t in noteTimes {
                    let x = CGFloat(t - rangeStartMs) / CGFloat(rangeEndMs - rangeStartMs) * size.width
                    ticks.addRect(CGRect(x: x - 0.25, y: size.height * 0.62, width: 0.5, height: size.height * 0.33))
                }
                context.fill(ticks, theme.tap)
            }
        }
    }
}
