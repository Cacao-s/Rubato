import Testing

@testable import RubatoAudio

@MainActor
struct SilentSongPlayerTests {
    private let clock = FakeNanoClock(100_000 * msNanos)
    private let player: SilentSongPlayer

    init() {
        let clock = clock
        player = SilentSongPlayer { clock.now }
    }

    @Test func hasNoAudioAndStartsPaused() {
        #expect(!player.hasAudio)
        #expect(!player.isPlaying)
        #expect(player.songTimeAt(clock.now) == 0)
    }

    @Test func followsSystemClockFromStartPosition() {
        player.playFrom(-3_000_000)
        #expect(player.isPlaying)
        #expect(player.isClockLocked)
        #expect(player.songTimeAt(clock.now) == -3_000_000)
        #expect(player.songTimeAt(clock.now + 1_000 * msNanos) == -2_000_000)
        #expect(player.songTimeAt(clock.now - 16 * msNanos) == -3_016_000)
    }

    @Test func pauseFreezesAndResumeRewinds() {
        player.playFrom(10_000_000)
        clock.now += 5_000 * msNanos
        player.pause()
        #expect(!player.isPlaying)
        #expect(player.songTimeAt(clock.now + 60_000 * msNanos) == 15_000_000)

        clock.now += 30_000 * msNanos
        player.playFrom(13_000_000)
        #expect(player.songTimeAt(clock.now) == 13_000_000)
        #expect(player.songTimeAt(clock.now + 500 * msNanos) == 13_500_000)
    }

    @Test func slowSpeedWalksSourceTimeSlowerFromTheStartPosition() {
        player.speed = 0.5
        player.playFrom(10_000_000)
        #expect(player.songTimeAt(clock.now) == 10_000_000)
        #expect(player.songTimeAt(clock.now + 1_000 * msNanos) == 10_500_000)
        clock.now += 2_000 * msNanos
        player.pause()
        #expect(player.songTimeAt(clock.now + 60_000 * msNanos) == 11_000_000)
    }

    @Test func speedOnlyChangesOnTheNextPlayFrom() {
        player.playFrom(0)
        player.speed = 0.5
        #expect(player.songTimeAt(clock.now + 1_000 * msNanos) == 1_000_000)
        player.playFrom(0)
        #expect(player.songTimeAt(clock.now + 1_000 * msNanos) == 500_000)
    }
}
