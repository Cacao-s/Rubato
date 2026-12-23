import RubatoCore
import Testing

@testable import RubatoEditing

@Suite struct EditLatencyTests {
    private let rate = 44_100

    private func normalClock(_ startSongUs: Int64) -> AnySongClock {
        let snapshot = ClockSnapshot.running(0, startSongUs)
        return AnySongClock { snapshot.songTimeAt($0) }
    }

    private func slowClock(_ startSongUs: Int64, _ speed: Double) -> AnySongClock {
        let map = SpeedMap(startSourceFrame: startSongUs * Int64(rate) / 1_000_000, speed: speed, sampleRate: rate)
        let snapshot = ClockSnapshot.running(0, 0)
        return AnySongClock { map.sourceUsAt(snapshot.songTimeAt($0)) }
    }

    @Test func normalSpeedTakesTheWholeCorrectionOffTheSongTime() {
        let clock = normalClock(10_000_000)
        let press: Int64 = 2_000_000_000
        #expect(clock.songTimeAt(press) == 12_000_000)
        #expect(EditLatency.songUsAt(clock, pressNanos: press, compensationMs: 30) == 11_970_000)
        #expect(EditLatency.songUsAt(clock, pressNanos: press, compensationMs: 360) == 11_640_000)
    }

    @Test func halfSpeedTakesOffOnlyHalfOfTheCorrectionInSongTime() {
        let clock = slowClock(10_000_000, 0.5)
        let press: Int64 = 2_000_000_000
        #expect(clock.songTimeAt(press) == 11_000_000)
        #expect(EditLatency.songUsAt(clock, pressNanos: press, compensationMs: 360) == 10_820_000)
    }

    @Test func threeQuarterSpeedScalesTheCorrectionByTheSpeed() {
        let clock = slowClock(0, 0.75)
        let press: Int64 = 4_000_000_000
        #expect(clock.songTimeAt(press) == 3_000_000)
        #expect(EditLatency.songUsAt(clock, pressNanos: press, compensationMs: 360) == 3_000_000 - 270_000)
    }

    @Test func aFrozenClockStaysWhereItIs() {
        let snapshot = ClockSnapshot.frozen(5_000_000)
        #expect(EditLatency.songUsAt(snapshot, pressNanos: 1_000_000_000, compensationMs: 360) == 5_000_000)
    }
}
