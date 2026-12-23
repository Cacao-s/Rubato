import Foundation
import RubatoCore

public enum DensityAdjuster {
    public static let minValue = 0.5
    public static let maxValue = 2.0

    public static func apply(_ chart: Chart, value: Double, config: GeneratorConfig = GeneratorConfig()) -> Chart {
        precondition(
            value >= minValue && value <= maxValue, "density value must be \(minValue)..\(maxValue): \(value)")
        let rounded = round1(value)
        let manual = chart.notes.filter { $0.source == .manual }
        let auto = chart.notes.filter { $0.source == .auto }
        let grid = chart.timing.beats.count >= 2 ? BeatIndex(chart.timing.beats) : nil
        let adjusted = select(
            chart.sweep, grid, fixed: manual.filter(\.enabled), adjustable: auto,
            base: chart.density.base, value: rounded, config)
        var result = chart
        result.density = Density(value: rounded, base: chart.density.base)
        result.notes = (manual + adjusted).sortedInNoteOrder()
        return result
    }

    static func select(
        _ sweep: Sweep, _ grid: BeatIndex?, fixed: [Note], adjustable: [Note], base: Int, value: Double,
        _ config: GeneratorConfig
    ) -> [Note] {
        var placer = Placer(NotePlacement(sweep), config.placement)
        for note in fixed { placer.add(note) }
        let target = (value * Double(base)).roundToInt()
        let ranked = adjustable.indices.stableSorted {
            let a = adjustable[$0]
            let b = adjustable[$1]
            let ia = a.importance ?? 0
            let ib = b.importance ?? 0
            if ia != ib { return ia > ib }
            return a.t != b.t ? a.t < b.t : a.x < b.x
        }
        var result = adjustable.map { $0.withEnabled(false) }
        let goal = value >= 1.0 ? target : base
        var count = 0
        for i in ranked {
            if count >= goal { break }
            let on = adjustable[i].withEnabled(true)
            if let note = placer.check(on) == nil ? on : placer.best(NoteSpec.of(on)) {
                placer.add(note)
                result[i] = note
                count += 1
            }
        }
        if count > target {
            func windowOf(_ note: Note) -> Int64 {
                guard let grid else { return note.t / 1000 }
                return Int64((grid.position(Double(note.t)) / config.floorWindowBeats).rounded(.down))
            }
            var perWindow: [Int64: Int] = [:]
            for note in result where note.enabled { perWindow[windowOf(note), default: 0] += 1 }
            let keepFloor = value > minValue + 1e-9
            for i in ranked.reversed() {
                if count <= target { break }
                let note = result[i]
                if !note.enabled { continue }
                let window = windowOf(note)
                if keepFloor && perWindow[window]! <= 1 { continue }
                result[i] = note.withEnabled(false)
                perWindow[window]! -= 1
                count -= 1
            }
        }
        return result
    }
}
