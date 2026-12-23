import RubatoEditing
import RubatoGenerator

extension AddRejection {
    public func text() -> UiText {
        switch self {
        case .duplicate: UiText(.s8_reject_duplicate)
        case .outOfRange: UiText(.s8_reject_out_of_range)
        case .coveredByLong: UiText(.s8_reject_covered_by_long)
        case .coversOthers: UiText(.s8_reject_covers_others)
        case .tooClose: UiText(.s8_reject_too_close)
        case .tooManySimultaneous: UiText(.s8_reject_too_many)
        case .flatLine: UiText(.s8_reject_flat_line)
        }
    }
}

extension RangeProblem {
    public func text() -> UiText {
        switch self {
        case .tooShort: UiText(.s31_problem_too_short)
        case .tooLong: UiText(.s31_problem_too_long)
        case .beforeStart: UiText(.s31_problem_before_start)
        case .beyondSong: UiText(.s31_problem_beyond_song)
        }
    }
}

extension SnapDivision {
    public var label: StringKey {
        switch self {
        case .off: .s8_snap_off
        case .whole: .s8_snap_whole
        case .half: .s8_snap_half
        case .third: .s8_snap_third
        case .quarter: .s8_snap_quarter
        }
    }
}

/// What applying the range on S31 would do.
public func describeRange(_ plan: RangePlan) -> UiText {
    func span(_ span: TimeSpan) -> UiText {
        UiText(.s31_span, .string(minuteSecond(span.startMs)), .string(minuteSecond(span.endMs)))
    }
    switch plan {
    case .invalid(let problem): return problem.text()
    case .unchanged: return UiText(.s31_plan_unchanged)
    case .immediate(let hidden, let returning):
        if hidden > 0 && returning > 0 { return UiText(.s31_plan_hidden_returning, .int(hidden), .int(returning)) }
        if hidden > 0 { return UiText(.s31_plan_hidden, .int(hidden)) }
        if returning > 0 { return UiText(.s31_plan_returning, .int(returning)) }
        return UiText(.s31_plan_none)
    case .needAnalysis(let missing, let hidden, _):
        let spans = missing.map(span)
        let joined = spans.dropFirst().reduce(spans.first) { list, next in
            list.map { UiText(.s31_span_join, .text($0), .text(next)) }
        }
        let arg = joined.map(UiText.Arg.text) ?? .string("")
        return hidden > 0 ? UiText(.s31_plan_new_hidden, arg, .int(hidden)) : UiText(.s31_plan_new, arg)
    case .noMusic(_, let reachable):
        guard let reachable else { return UiText(.s31_plan_no_music) }
        return UiText(
            .s31_plan_no_music_reach, .string(minuteSecond(reachable.startMs)), .string(minuteSecond(reachable.endMs)))
    }
}
