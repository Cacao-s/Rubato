import RubatoAudio
import Testing

@testable import RubatoKit

@MainActor
struct LiveSongPlayerTests {
    struct InUse: Error {}

    final class FakeFocus: AudioFocus {
        var granted = true
        var requests = 0
        var held = false

        func requestFocus() throws {
            requests += 1
            guard granted else { throw InUse() }
            held = true
        }
        func abandonFocus() { held = false }
    }

    private let song = SilentSongPlayer()
    private let focus = FakeFocus()

    @Test func theSessionIsOursBeforeTheSongPlaysAndGivenBackAfter() {
        let player = LiveSongPlayer(song, focus: focus)
        #expect(player.playFrom(1_000))
        #expect(song.isPlaying && focus.held)
        #expect(player.playFrom(2_000))
        #expect(focus.requests == 1, "moving while playing does not ask again")
        player.pause()
        #expect(player.playFrom(3_000))
        #expect(focus.requests == 2, "a call may have taken the session while paused")
        player.release()
        #expect(!song.isPlaying && !focus.held)
    }

    @Test func nothingPlaysWithoutTheSession() {
        focus.granted = false
        #expect(!LiveSongPlayer(song, focus: focus).playFrom(1_000))
        #expect(!song.isPlaying)
    }
}
