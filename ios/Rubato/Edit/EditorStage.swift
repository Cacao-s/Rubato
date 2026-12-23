import RubatoCore
import RubatoEditing
import RubatoKit
import RubatoRender
import SwiftUI

@MainActor
final class EditorRenderers {
    private var made: EditorRenderer?

    func renderer(_ theme: ThemeColors) -> EditorRenderer {
        if let made, made.theme == theme { return made }
        let renderer = EditorRenderer(theme: theme) { tr(.s8_beat, $0) }
        made = renderer
        return renderer
    }
}

struct EditorStage: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ObservedObject var controller: EditorController
    let frames: EditorFrames
    let hints: Bool

    var body: some View {
        EditorPage(controller: controller, frames: frames)
            .overlay {
                GeometryReader { proxy in
                    ZStack {
                        if hints && controller.notice == nil {
                            StageHint(mode: controller.mode)
                                .dynamicTypeSize(...DynamicTypeSize.large)
                                .transition(.asymmetric(insertion: .opacity.animation(.easeOut(duration: 0.2).delay(0.16)), removal: .identity))
                        }
                        if let notice = controller.notice {
                            StageNotice(text: notice.text())
                                .transition(reduceMotion ? .opacity : .asymmetric(insertion: .opacity.combined(with: .offset(y: 8)), removal: .opacity))
                        }
                    }
                    .padding(.horizontal, 10)
                    .padding(.bottom, max(proxy.size.height * 0.025, 4))
                    .frame(width: proxy.size.width, height: proxy.size.height, alignment: .bottom)
                }
                .allowsHitTesting(false)
                .animation(.easeOut(duration: 0.18), value: controller.notice)
            }
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(theme.imageOutline, lineWidth: 1).allowsHitTesting(false))
            .onChange(of: controller.notice) { notice in if let notice { announce(notice.text()) } }
            .onChange(of: controller.reject) { reject in if reject != nil { Haptics.notify(.warning) } }
    }
}

private struct EditorPage: View {
    @Environment(\.appTheme) private var theme
    @State private var renderers = EditorRenderers()
    @ObservedObject var controller: EditorController
    @ObservedObject var frames: EditorFrames

    var body: some View {
        let state = controller.state
        let page = controller.page
        let (from, to) = page.labelSpan(rangeStartMs: state.rangeStartMs, rangeEndMs: state.rangeEndMs)
        let header = PassHeader(number: Int(page.passIndex - controller.firstPassIndex) + 1, fromMs: from, toMs: to, down: page.direction == .down)
        EditorSurface(renderer: renderers.renderer(theme), scene: scene(page), onLayout: { controller.viewHeight = Double($0.height) }) { action, x, y, _ in
            touch(action, x, y)
        }
        .overlay { header }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(header.text)
        .accessibilityAddTraits(.allowsDirectInteraction)
        .accessibilityIdentifier("s8.stage")
    }

    private func scene(_ page: PassPage) -> EditorScene {
        var scene = EditorScene(state: controller.state, page: page, snap: controller.snap, timeMs: controller.timeMs)
        scene.gesturePreview = controller.gesturePreview
        scene.reject = controller.reject.map { EditorScene.Reject(note: $0.note, blockers: $0.blockers) }
        return scene
    }

    private func touch(_ action: TouchAction, _ x: Double, _ y: Double) {
        switch action {
        case .down: controller.touchDown(x, y)
        case .move: controller.touchMove(x, y)
        case .up: controller.touchUp()
        case .cancel: controller.cancelGesture()
        }
    }
}

private struct PassHeader: View {
    @Environment(\.appTheme) private var theme
    let number: Int
    let fromMs: Int64
    let toMs: Int64
    let down: Bool

    @MainActor
    var text: String {
        tr(.s8_pass_header, number, EditorRenderer.clock(fromMs), EditorRenderer.clock(toMs), tr(down ? .s8_sweep_down : .s8_sweep_up))
    }

    var body: some View {
        GeometryReader { proxy in
            Text(text)
                .type(.secondary, weight: .medium)
                .monospacedDigit()
                .dynamicTypeSize(...DynamicTypeSize.large)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
                .foregroundStyle(theme.text)
                .padding(.leading, proxy.size.width * (Geometry.pauseRight + 0.025))
                .padding(.trailing, 10)
                .frame(height: proxy.size.height * Geometry.pauseBottom)
        }
        .allowsHitTesting(false)
    }
}

struct StageHint: View {
    @Environment(\.appTheme) private var theme
    let mode: RubatoKit.EditMode

    private var phrases: [String] {
        let hints = mode.hints
        return hints.count == 1 ? hints : hints.map { $0.replacingOccurrences(of: " ", with: "\u{A0}") }
    }

    var body: some View {
        Text(phrases.joined(separator: "   "))
            .type(.caption)
            .foregroundStyle(theme.secondaryText)
            .multilineTextAlignment(.center)
            .lineLimit(2)
            .minimumScaleFactor(0.85)
    }
}

private struct StageNotice: View {
    @Environment(\.appTheme) private var theme
    let text: String

    private var withoutOrphan: String {
        let words = text.components(separatedBy: " ")
        guard words.count > 4 else { return text }
        return (words.dropLast(3) + [words.suffix(3).joined(separator: "\u{A0}")]).joined(separator: " ")
    }

    var body: some View {
        Text(withoutOrphan)
            .type(.secondary, weight: .medium)
            .foregroundStyle(theme.text)
            .multilineTextAlignment(.center)
            .lineLimit(2)
            .minimumScaleFactor(0.85)
            .padding(.horizontal, 14)
            .padding(.vertical, 6)
            .background {
                RoundedRectangle(cornerRadius: 14, style: .continuous).fill(theme.floating).shadow(color: .black.opacity(0.18), radius: 8, y: 3)
            }
    }
}

extension RubatoKit.EditMode {
    @MainActor
    var hints: [String] {
        switch self {
        case .add: [tr(.s8_hint_add_tap), tr(.s8_hint_add_hold), tr(.s8_hint_add_line)]
        case .remove: [tr(.s8_hint_remove)]
        }
    }
}
