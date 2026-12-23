import RubatoCore
import RubatoKit
import RubatoRender
import SwiftUI

struct CalibrationView: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.layout) private var layout
    let phase: CalibrationPhase
    let tapCount: Int
    let device: OutputDevice?
    let savedMs: Int?
    let offsetMs: Int
    let fromStart: Bool
    let onBegin: () -> Void
    let onTap: (TimeInterval) -> Void
    let onRetry: () -> Void
    let onSave: () -> Void
    let onAdjust: (Int) -> Void
    let onSkip: (() -> Void)?
    let onBack: () -> Void

    private var running: Bool { phase == .running }

    private var showsWarmup: Bool { layout.roomy || dynamicTypeSize <= .large || running || phase == .idle(nil) }

    var body: some View {
        ZStack {
            if running {
                MultiTouchSurface(onDown: { $0.forEach(onTap) })
                    .ignoresSafeArea()
                    .accessibilityElement()
                    .accessibilityLabel(tr(.calibration_tap_along))
                    .accessibilityAddTraits([.allowsDirectInteraction, .startsMediaSession])
                    .accessibilityIdentifier("s10.surface")
            }
            VStack(alignment: .leading, spacing: 8) {
                PageHeader(tr(fromStart ? .calibration_title_start : .calibration_title), id: "s10", onBack: onBack, swipesBack: !running)
                facts.allowsHitTesting(false)
                Spacer(minLength: 0).layoutPriority(-1)
                center.frame(maxWidth: .infinity)
                Spacer(minLength: 0).layoutPriority(-1)
                if !running, device != nil { manual }
            }
            .pagePadding()
        }
        .defersEdgeGestures(running)
        .onChange(of: phase) { phase in
            switch phase {
            case .measured: Haptics.notify(.success)
            case .idle(.some): Haptics.notify(.error)
            default: break
            }
        }
    }

    private var facts: some View {
        Fitting {
            HStack(spacing: 24) {
                Text(tr(.calibration_output, outputLabel(device)))
                Spacer(minLength: 0)
                current
            }
        } narrow: {
            VStack(alignment: .leading, spacing: 2) {
                Text(tr(.calibration_output, outputLabel(device)))
                current
            }
        }
        .type(.body)
        .foregroundStyle(theme.secondaryText)
    }

    private var current: some View {
        Text(savedMs.map { tr(.calibration_current, formatOffset($0)) } ?? tr(.calibration_not_yet)).monospacedDigit()
    }

    private var center: some View {
        VStack(spacing: layout.roomy ? 24 : 14) {
            Text(tr(running ? .calibration_tap_along : .calibration_wear))
                .type(.heading)
                .foregroundStyle(theme.text)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 520 * layout.scale)
                .fixedSize(horizontal: false, vertical: true)
            VStack(spacing: 8) {
                TapDots(filled: tapCount)
                if showsWarmup {
                    Text(tr(.calibration_warmup, CalibrationParams.warmupTaps))
                        .type(.secondary)
                        .foregroundStyle(theme.secondaryText)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(tr(.calibration_warmup, CalibrationParams.warmupTaps))
            .accessibilityValue("\(tapCount) / \(CalibrationParams.tapCount)")
            .allowsHitTesting(false)
            outcome.frame(minHeight: layout.scaled(44))
        }
    }

    @ViewBuilder
    private var outcome: some View {
        switch phase {
        case .idle(let error):
            VStack(spacing: 12) {
                if let error { WarningLine(tr(error.message)).accessibilityIdentifier("s10.error") }
                HStack(spacing: 12) {
                    if let onSkip {
                        Button(tr(.calibration_skip), action: onSkip).buttonStyle(.themed(.secondary)).accessibilityIdentifier("s10.skip")
                    }
                    Button(tr(.calibration_start), action: onBegin)
                        .buttonStyle(.themed(.primary))
                        .disabled(device == nil)
                        .accessibilityIdentifier("s10.start")
                }
            }
        case .running: Color.clear.frame(height: 1).accessibilityHidden(true)
        case .measured(let measured):
            VStack(spacing: 12) {
                Text(savedMs.map { tr(.calibration_measured_before, formatOffset(measured), formatOffset($0)) } ?? tr(.calibration_measured, formatOffset(measured)))
                    .type(.title)
                    .monospacedDigit()
                    .foregroundStyle(theme.text)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("s10.measured")
                HStack(spacing: 12) {
                    Button(tr(.calibration_retry), action: onRetry).buttonStyle(.themed(.secondary)).accessibilityIdentifier("s10.retry")
                    Button(tr(.calibration_save), action: onSave).buttonStyle(.themed(.primary)).accessibilityIdentifier("s10.save")
                }
            }
        }
    }

    private var manual: some View {
        Fitting {
            HStack(spacing: 20) {
                stepper
                Spacer(minLength: 0)
                hint
            }
        } narrow: {
            VStack(alignment: .leading, spacing: 6) {
                stepper
                hint
            }
        }
    }

    private var stepper: some View {
        StepperControl(label: tr(.calibration_manual), value: tr(.offset_ms, formatOffset(offsetMs)), id: "s10.offset", minWidth: 92, onStep: onAdjust)
    }

    private var hint: some View {
        Text(tr(.calibration_manual_hint, CalibrationParams.offsetStepMs)).type(.secondary).foregroundStyle(theme.secondaryText)
    }
}

private struct TapDots: View {
    @Environment(\.appTheme) private var theme
    @Environment(\.layout) private var layout
    let filled: Int

    var body: some View {
        let size = layout.scaled(layout.stacked ? 14 : 18)
        HStack(spacing: size * 0.55) {
            ForEach(0..<CalibrationParams.tapCount, id: \.self) { index in
                let warmup = index < CalibrationParams.warmupTaps
                ZStack {
                    Circle().strokeBorder(theme.secondaryText.opacity(warmup ? 0.45 : 0.8), lineWidth: 1.5)
                    Circle()
                        .fill(warmup ? theme.secondaryText : theme.tint)
                        .scaleEffect(index < filled ? 1 : 0.4)
                        .opacity(index < filled ? 1 : 0)
                }
                .frame(width: warmup ? size * 0.7 : size, height: warmup ? size * 0.7 : size)
                .padding(.trailing, index == CalibrationParams.warmupTaps - 1 ? size * 0.7 : 0)
            }
        }
        .animation(.easeOut(duration: 0.12), value: filled)
    }
}
