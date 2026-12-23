import RubatoEditing
import RubatoKit
import RubatoRender
import SwiftUI

struct EditorScreen: View {
    @Environment(\.layout) private var metrics
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @AppStorage("edit_snap") private var savedSnap = SnapDivision.default.rawValue
    @State private var frames = EditorFrames()
    @State private var keptAwake = false
    @ObservedObject var controller: EditorController

    private var panelOpen: Bool { controller.panel != .none }
    private var busy: Bool { controller.playing || controller.extendProgress != nil }

    var body: some View {
        GeometryReader { proxy in
            let crowded = CrowdedSpots.times(controller.state.playable, limit: controller.maxFingers)
            let banners = banners(crowded)
            let layout = EditorLayout(size: proxy.size, insets: proxy.safeAreaInsets, metrics: metrics, text: textScale, banners: banners.count)
            ZStack(alignment: .bottom) {
                workspace(layout, banners: banners, crowded: crowded)
                    .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
                    .allowsHitTesting(controller.pendingDraft == nil)
                    .accessibilityAction(.escape, controller.requestExit)
                    .accessibilityHidden(panelOpen || controller.dialogOpen)
                panel
                    .padding(.horizontal, layout.margin)
                    .padding(.bottom, layout.bottom)
                    .accessibilityHidden(controller.dialogOpen)
                EditorDialogs(controller: controller)
            }
            .frame(width: proxy.size.width, height: proxy.size.height, alignment: .bottom)
            .animation(.easeOut(duration: 0.24), value: controller.panel)
        }
        .systemEdgesDeferred()
        .onAppear {
            controller.snap = SnapDivision(rawValue: savedSnap) ?? .default
            frames.start(controller)
        }
        .onDisappear {
            frames.stop()
            if keptAwake { UIApplication.shared.isIdleTimerDisabled = false }
        }
        .onChange(of: controller.snap) { savedSnap = $0.rawValue }
        .onChange(of: busy) {
            keptAwake = $0
            UIApplication.shared.isIdleTimerDisabled = $0
        }
    }

    private var textScale: CGFloat {
        let traits = UITraitCollection(preferredContentSizeCategory: UIContentSizeCategory(min(typeSize, .xxxLarge)))
        return UIFontMetrics(forTextStyle: .body).scaledValue(for: 100, compatibleWith: traits) / 100
    }

    private func workspace(_ layout: EditorLayout, banners: [EditorBanner], crowded: [Int64]) -> some View {
        VStack(spacing: layout.gap) {
            EditorToolbar(controller: controller, twoRows: layout.twoRowBar, spacing: layout.gap, locked: panelOpen, keys: !controller.dialogOpen)
            ForEach(banners) { banner in
                EditorBannerRow(banner: banner) { act(banner, crowded) }.frame(height: layout.row)
            }
            if layout.stacked {
                VStack(spacing: layout.gap) {
                    stage(layout)
                    strip(layout).modifier(Idle(idle: panelOpen))
                }
                .frame(maxHeight: .infinity)
            } else {
                HStack(alignment: layout.rail ? .center : .top, spacing: layout.columnGap) {
                    leading(layout).frame(width: layout.side).modifier(Idle(idle: panelOpen))
                    stage(layout)
                    trailing(layout).frame(width: layout.side).modifier(Idle(idle: panelOpen))
                }
                .frame(height: layout.stage.height)
                .frame(maxHeight: .infinity)
            }
            EditorTransport(
                controller: controller, frames: frames, labelled: layout.labelledTransport, timeOnTop: layout.timeOnTop, spacing: layout.gap,
                keys: !panelOpen && !controller.dialogOpen
            )
            .modifier(Idle(idle: panelOpen, opacity: 0))
            EditorTrack(controller: controller, frames: frames, crowded: crowded)
                .frame(height: layout.timeline)
                .modifier(Idle(idle: panelOpen, opacity: 0))
        }
        .padding(.horizontal, layout.margin)
        .padding(.top, layout.top)
        .padding(.bottom, layout.bottom)
    }

    private func stage(_ layout: EditorLayout) -> some View {
        EditorStage(controller: controller, frames: frames, hints: layout.hints == .stage)
            .frame(width: layout.stage.width, height: layout.stage.height)
    }

    private func leading(_ layout: EditorLayout) -> some View {
        VStack(spacing: layout.tight ? 6 : 12) {
            ModePicker(controller: controller, form: layout.rail ? .rail : .column)
            if layout.hints == .column { ColumnHints(mode: controller.mode) }
        }
    }

    private func trailing(_ layout: EditorLayout) -> some View {
        let form: ToolForm = layout.rail ? .rail : .column
        return VStack(spacing: layout.tight ? 4 : 6) {
            PlaybackTools(controller: controller, form: form)
            NoteTotals(auto: controller.state.autoCount, manual: controller.state.manualCount, form: form).padding(.top, layout.tight ? 0 : 4)
        }
    }

    @ViewBuilder
    private func strip(_ layout: EditorLayout) -> some View {
        let totals = NoteTotals(auto: controller.state.autoCount, manual: controller.state.manualCount, form: .strip)
        if metrics.stacked {
            VStack(spacing: 8) {
                StageHint(mode: controller.mode).frame(minHeight: 32 * metrics.scale, alignment: .top)
                ModePicker(controller: controller, form: .strip)
                HStack(spacing: 8) { PlaybackTools(controller: controller, form: .strip) }
                totals
            }
        } else {
            HStack(spacing: 10) {
                ModePicker(controller: controller, form: .strip).frame(width: layout.side * 0.32)
                PlaybackTools(controller: controller, form: .strip)
                totals.padding(.leading, 6)
            }
        }
    }

    @ViewBuilder
    private var panel: some View {
        switch controller.panel {
        case .none: EmptyView()
        case .density: DensityPanel(controller: controller).transition(panelTransition)
        case .range: RangePanel(controller: controller).transition(panelTransition)
        }
    }

    private var panelTransition: AnyTransition {
        reduceMotion ? .opacity : .asymmetric(insertion: .move(edge: .bottom).combined(with: .opacity), removal: .offset(y: 24).combined(with: .opacity))
    }

    private func banners(_ crowded: [Int64]) -> [EditorBanner] {
        var banners: [EditorBanner] = controller.hasMusic ? [] : [.missingMusic]
        if let limit = controller.maxFingers, !crowded.isEmpty, metrics.roomy || banners.isEmpty {
            banners.append(.crowded(spots: crowded.count, limit: limit))
        }
        return banners
    }

    private func act(_ banner: EditorBanner, _ crowded: [Int64]) {
        switch banner {
        case .missingMusic: controller.requestReassign()
        case .crowded: if let next = CrowdedSpots.next(crowded, after: controller.timeMs) { controller.seekTo(next) }
        }
    }
}

private struct Idle: ViewModifier {
    let idle: Bool
    var opacity = 0.5

    func body(content: Content) -> some View {
        content.disabled(idle).opacity(idle ? opacity : 1)
    }
}

enum EditorBanner: Identifiable {
    case missingMusic
    case crowded(spots: Int, limit: Int)

    var id: String {
        switch self {
        case .missingMusic: "missing"
        case .crowded: "crowded"
        }
    }

    @MainActor
    var text: String {
        switch self {
        case .missingMusic: tr(.s8_music_missing)
        case .crowded(let spots, let limit): tr(.s8_crowded, spots, limit)
        }
    }

    @MainActor
    var action: String {
        switch self {
        case .missingMusic: tr(.s8_reassign)
        case .crowded: tr(.s8_crowded_next)
        }
    }
}

private struct EditorBannerRow: View {
    @Environment(\.appTheme) private var theme
    let banner: EditorBanner
    let action: () -> Void

    var body: some View {
        HStack(spacing: 8) {
            HStack(spacing: 8) {
                Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(theme.warning)
                Text(banner.text).foregroundStyle(theme.text).lineLimit(2).minimumScaleFactor(0.8)
            }
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("s8.banner.\(banner.id)")
            Spacer(minLength: 0)
            Button(banner.action, action: action).buttonStyle(.themed(.plain)).fixedSize().accessibilityIdentifier("s8.banner.\(banner.id).action")
        }
        .type(.secondary, weight: .medium)
        .padding(.leading, 14)
        .padding(.trailing, 4)
        .frame(maxHeight: .infinity)
        .background(theme.panel, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    }
}

extension View {
    @ViewBuilder
    fileprivate func systemEdgesDeferred() -> some View {
        if #available(iOS 16, *) { defersSystemGestures(on: .vertical) } else { self }
    }
}
