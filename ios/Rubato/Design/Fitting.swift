import SwiftUI

extension View {
    func onSize(_ action: @escaping (CGSize) -> Void) -> some View {
        background {
            GeometryReader { proxy in
                Color.clear
                    .onAppear { action(proxy.size) }
                    .onChange(of: proxy.size, perform: action)
            }
        }
    }
}

struct Fitting<Wide: View, Narrow: View>: View {
    @State private var available: CGFloat?
    @State private var needed: CGFloat = 0
    let alignment: Alignment
    @ViewBuilder let wide: Wide
    @ViewBuilder let narrow: Narrow

    init(alignment: Alignment = .leading, @ViewBuilder wide: () -> Wide, @ViewBuilder narrow: () -> Narrow) {
        self.alignment = alignment
        self.wide = wide()
        self.narrow = narrow()
    }

    private var fits: Bool { available.map { needed <= $0 + 0.5 } ?? true }

    var body: some View {
        ZStack {
            if fits { wide } else { narrow }
        }
        .frame(minWidth: 0, maxWidth: .infinity, alignment: alignment)
        .onSize { available = $0.width }
        .background {
            wide
                .fixedSize()
                .onSize { needed = $0.width }
                .hidden()
                .accessibilityHidden(true)
                .allowsHitTesting(false)
        }
    }
}

struct SwapSymbol: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let name: String

    var body: some View {
        ZStack {
            Image(systemName: name)
                .id(name)
                .transition(reduceMotion ? .opacity : .scale(scale: 0.25).combined(with: .opacity))
        }
        .animation(.spring(response: 0.3, dampingFraction: 1), value: name)
    }
}
