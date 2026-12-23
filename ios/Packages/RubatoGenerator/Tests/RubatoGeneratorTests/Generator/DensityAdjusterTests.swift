import RubatoCore
import Testing

@testable import RubatoGenerator

@Suite(.timeLimit(.minutes(5)))
struct DensityAdjusterTests {
    private let start: Int64 = 2_000
    private let end: Int64 = 30_000
    private let beat = Fixtures.beat
    private let generated: Chart
    private let edited: Chart
    private let manual: [Note] = [
        .tap(TapNote(t: 5_250, x: 0.9, source: .manual)),
        .tap(TapNote(t: 12_750, x: 0.1, source: .manual)),
    ]

    init() throws {
        generated = try ChartGenerator.generate(
            AnalysisInput(onsets: Fixtures.drums(0, 40_000), beats: Fixtures.grid()),
            rangeStartMs: start, rangeEndMs: end
        ).chart
        var chart = generated
        chart.notes = (generated.notes.filter { $0.t != 5_250 && $0.t != 12_750 } + manual).sortedInNoteOrder()
        edited = chart
    }

    private func autoOn(_ chart: Chart) -> [Note] { chart.notes.filter { $0.source == .auto && $0.enabled } }

    private func windows(_ chart: Chart) -> Set<Int64> {
        Set(autoOn(chart).map { ($0.t - generated.timing.beats[0]) / (2 * beat) })
    }

    @Test(arguments: [0.5, 0.7, 1.0, 1.6, 2.0])
    func manualNotesAreNeverTouched(value: Double) {
        let adjusted = DensityAdjuster.apply(edited, value: value)
        #expect(adjusted.notes.filter { $0.source == .manual } == manual)
        #expect(adjusted.density.value == value)
        #expect(adjusted.density.base == edited.density.base)
        Fixtures.assertPlayable(adjusted, start, end)
    }

    @Test func backToOneIsExactlyTheGeneratedChart() {
        let down = DensityAdjuster.apply(generated, value: 0.5)
        let up = DensityAdjuster.apply(down, value: 2.0)
        #expect(DensityAdjuster.apply(up, value: 1.0) == generated)
        #expect(generated.density.base == autoOn(generated).count)
    }

    @Test func lowestValueRemovesTheLeastImportantFirst() {
        let on = autoOn(DensityAdjuster.apply(generated, value: 0.5))
        #expect(on.count == (0.5 * Double(generated.density.base)).roundToInt())
        let off = autoOn(generated).filter { kept in !on.contains { $0.t == kept.t && $0.x == kept.x } }
        #expect(on.map { $0.importance! }.min()! >= off.map { $0.importance! }.max()!)
    }

    @Test func goingDownKeepsOneNoteEveryTwoBeatsUnlessAtTheBottom() {
        let down = DensityAdjuster.apply(generated, value: 0.6)
        #expect(windows(down) == windows(generated))
        #expect(autoOn(down).count >= (0.6 * Double(generated.density.base)).roundToInt())
    }

    @Test func goingUpFillsFromThePool() {
        let base = generated.density.base
        let on = autoOn(DensityAdjuster.apply(generated, value: 2.0))
        #expect(on.count > base)
        #expect(on.count <= 2 * base)
        for note in autoOn(generated) { #expect(on.contains { $0.t == note.t && $0.x == note.x }) }
    }

    @Test func valueOutsideTheSliderIsRejected() async {
        await #expect(processExitsWith: .failure) { _ = DensityAdjuster.apply(try Self.sample(), value: 0.4) }
        await #expect(processExitsWith: .failure) { _ = DensityAdjuster.apply(try Self.sample(), value: 2.1) }
        await #expect(processExitsWith: .success) { _ = DensityAdjuster.apply(try Self.sample(), value: 2.0) }
    }

    private static func sample() throws -> Chart {
        try ChartGenerator.generate(
            AnalysisInput(onsets: Fixtures.drums(0, 40_000), beats: Fixtures.grid()),
            rangeStartMs: 2_000, rangeEndMs: 30_000
        ).chart
    }
}
