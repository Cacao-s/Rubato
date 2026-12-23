import RubatoRender
import SwiftUI

struct ScrollTuning: UIViewRepresentable {
    var dismissesKeyboard = false
    var flashes = false

    func makeUIView(context: Context) -> Finder { Finder() }

    func updateUIView(_ view: Finder, context: Context) {
        view.tuning = self
        view.apply()
    }

    final class Finder: UIView {
        var tuning = ScrollTuning()
        private var flashed = false

        override init(frame: CGRect) {
            super.init(frame: frame)
            isUserInteractionEnabled = false
        }

        required init?(coder: NSCoder) { nil }

        override func didMoveToWindow() {
            super.didMoveToWindow()
            apply()
            guard window != nil, tuning.flashes, !flashed else { return }
            flashed = true
            DispatchQueue.main.async { [weak self] in self?.scrollView?.flashScrollIndicators() }
        }

        func apply() {
            guard let scrollView else { return }
            scrollView.alwaysBounceVertical = false
            if tuning.dismissesKeyboard { scrollView.keyboardDismissMode = .onDrag }
        }

        private var scrollView: UIScrollView? {
            sequence(first: self as UIView, next: \.superview).lazy.compactMap { $0 as? UIScrollView }.first
        }
    }
}

private struct BottomFade: ViewModifier {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let height: CGFloat

    func body(content: Content) -> some View {
        content.overlay(alignment: .bottom) {
            GeometryReader { proxy in
                let ground = theme.backdrop(at: proxy.frame(in: .global).maxY / max(layout.height, 1))
                LinearGradient(colors: [ground.color(alpha: 0), ground.color(alpha: 0.95)], startPoint: .top, endPoint: .bottom)
            }
            .frame(height: height)
            .allowsHitTesting(false)
        }
    }
}

extension View {
    func bottomFade(_ height: CGFloat = 24) -> some View { modifier(BottomFade(height: height)) }
}

struct FadingScroll<Content: View>: View {
    @State private var height: CGFloat = 0
    @State private var contentHeight: CGFloat?
    @State private var contentBottom: CGFloat = 0
    private let space = "fading-scroll"
    let hugs: Bool
    @ViewBuilder let content: Content

    init(hugs: Bool = false, @ViewBuilder content: () -> Content) {
        self.hugs = hugs
        self.content = content()
    }

    private var hasMore: Bool { contentBottom > height + 6 }

    var body: some View {
        ScrollView {
            content
                .frame(maxWidth: .infinity, alignment: .leading)
                .onSize { contentHeight = $0.height }
                .background {
                    GeometryReader { proxy in
                        let bottom = proxy.frame(in: .named(space)).maxY
                        Color.clear
                            .onAppear { contentBottom = bottom }
                            .onChange(of: bottom) { contentBottom = $0 }
                    }
                }
                .background(ScrollTuning(flashes: !hugs))
        }
        .coordinateSpace(name: space)
        .frame(maxHeight: hugs ? contentHeight ?? .infinity : .infinity)
        .onSize { height = $0.height }
        .mask {
            VStack(spacing: 0) {
                Color.black
                LinearGradient(colors: [.black, .black.opacity(hasMore ? 0.05 : 1)], startPoint: .top, endPoint: .bottom)
                    .frame(height: min(28, height))
            }
            .ignoresSafeArea(edges: .horizontal)
        }
        .animation(.easeOut(duration: 0.15), value: hasMore)
    }
}
