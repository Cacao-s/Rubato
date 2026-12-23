import SwiftUI

struct LayoutMetrics: Equatable {
    var width: CGFloat = 750
    var height: CGFloat = 375
    var roomy = false
    var zoom: CGFloat = 1

    var stacked: Bool { width < 600 }
    var wide: Bool { roomy && width >= 1000 }
    var listAboveDetail: Bool { stacked || (roomy && !wide) }
    var scale: CGFloat {
        guard roomy else { return zoom }
        return zoom * (wide ? 1.2 : width >= 700 ? 1.1 : 1)
    }
    var margin: CGFloat {
        if stacked { return 16 }
        return roomy ? 40 : 24
    }
    var columnGap: CGFloat { roomy ? 40 : 28 }
    var pageTop: CGFloat { roomy ? 24 : 10 }
    var pageBottom: CGFloat { roomy ? 24 : 10 }

    func zoomed(_ zoom: CGFloat) -> LayoutMetrics {
        var metrics = self
        metrics.zoom = zoom
        return metrics
    }

    func scaled(_ value: CGFloat) -> CGFloat { (value * scale).rounded() }
}

extension EnvironmentValues {
    @Entry var layout = LayoutMetrics()
}

struct PagePadding: ViewModifier {
    @Environment(\.layout) private var layout

    func body(content: Content) -> some View {
        content
            .padding(.horizontal, layout.margin)
            .padding(.top, layout.pageTop)
            .padding(.bottom, layout.pageBottom)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
    }
}

extension View {
    func pagePadding() -> some View { modifier(PagePadding()) }
}

struct TwoColumns<Leading: View, Trailing: View>: View {
    @Environment(\.layout) private var layout
    var leadingShare: CGFloat = 0.5
    @ViewBuilder let leading: Leading
    @ViewBuilder let trailing: Trailing

    private var contentWidth: CGFloat { layout.width - 2 * layout.margin - layout.columnGap }

    var body: some View {
        if layout.stacked {
            VStack(alignment: .leading, spacing: 24) {
                leading.frame(maxWidth: .infinity, alignment: .leading)
                trailing.frame(maxWidth: .infinity, alignment: .leading)
            }
        } else {
            HStack(alignment: .top, spacing: layout.columnGap) {
                leading.frame(maxWidth: .infinity, alignment: .leading)
                trailing.frame(maxWidth: leadingShare == 0.5 ? .infinity : contentWidth * (1 - leadingShare), alignment: .leading)
            }
        }
    }
}
