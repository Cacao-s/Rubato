import RubatoCore

/// The level as it is played when the judgement line runs faster than the level was made for.
///
/// The line decides how high a note sits, so at another speed the notes land elsewhere and can cover each other.
/// Times and kinds stay the same; only notes that would clash move sideways. Equal input gives an equal layout.
public enum SpeedLayout {
    public static func apply(_ chart: Chart, speed: PlaySpeed, rangeStartMs: Int64, rangeEndMs: Int64) -> Chart {
        if speed == .normal { return chart }
        var chart = chart
        chart.sweep.speed = speed
        var placer = Placer(NotePlacement(chart.sweep), PlacementConfig())
        chart.notes = chart.playableNotes(rangeStartMs: rangeStartMs, rangeEndMs: rangeEndMs)
            .sortedInNoteOrder()
            .map { placer.settle($0) }
        return chart
    }
}
