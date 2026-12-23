import RubatoRender
import SwiftUI

struct ThemedRoot<Content: View>: View {
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    let theme: ThemeColors
    @ViewBuilder let content: Content

    private var roomy: Bool { verticalSizeClass == .regular }

    var body: some View {
        GeometryReader { proxy in
            ZStack { content }
                .dynamicTypeSize(...(roomy && proxy.size.width >= 600 ? DynamicTypeSize.accessibility2 : .xxxLarge))
                .frame(width: proxy.size.width, height: proxy.size.height)
                .environment(\.layout, LayoutMetrics(width: proxy.size.width, height: proxy.size.height + proxy.safeAreaInsets.top + proxy.safeAreaInsets.bottom, roomy: roomy))
        }
        .background { Backdrop() }
        .environment(\.appTheme, theme)
        .tint(theme.tint)
        .preferredColorScheme(theme.colorScheme)
        .statusBarHidden()
        .animation(.easeOut(duration: 0.25), value: theme)
    }
}
