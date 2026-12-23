import RubatoCore
import Testing

@testable import RubatoAudio

@MainActor
@Suite(.timeLimit(.minutes(5)))
struct HitSoundPlayerTests {
    private let output = OfflineOutput()
    private let hits: HitSoundPlayer

    init() {
        hits = HitSoundPlayer(host: output.host)
        hits.sound = HitSound(samples: [Float](repeating: 0.25, count: 4_800 * 2), sampleRate: 48_000)
    }

    @Test func soundsInTheVeryNextBlock() {
        hits.start()
        output.run(0.1)
        let pressed = output.left.count
        hits.hit()
        output.run(0.2)
        #expect(output.left[..<pressed].allSatisfy { $0 == 0 })
        #expect(abs(output.left[pressed] - 0.25) < 0.001)
        #expect(output.left[(pressed + 4_800)...].allSatisfy { $0 == 0 })
    }

    @Test func overlapsAndPlaysTheSoftVersion() {
        hits.start()
        hits.hit()
        output.run(0.05)
        let second = output.left.count
        hits.hit(gain: 0.63)
        output.run(0.2)
        #expect(abs(output.left[second - 1] - 0.25) < 0.001)
        #expect(abs(output.left[second] - 0.25 * 1.63) < 0.001)
        #expect(abs(output.left[second + 4_000] - 0.25 * 0.63) < 0.001)
    }

    @Test func staysQuietWhenStoppedSwitchedOffOrOnBluetooth() {
        hits.hit()
        hits.start()
        hits.enabled = false
        hits.hit()
        hits.enabled = true
        hits.output = .bluetooth
        #expect(!hits.isAudible)
        hits.hit()
        output.run(0.1)
        #expect(output.left.allSatisfy { $0 == 0 })
        hits.playOnBluetooth = true
        hits.hit()
        output.run(0.05)
        #expect(output.left.contains { $0 > 0.2 })
    }

    @Test func stoppingDropsWhatWasRinging() {
        hits.start()
        hits.hit()
        output.run(0.02)
        hits.stop()
        let stopped = output.left.count
        hits.start()
        output.run(0.1)
        #expect(output.left[stopped...].allSatisfy { $0 == 0 })
    }

    @Test func loadsAThemeSoundAtTheOutputRate() throws {
        try hits.loadSound(Files.themeHit)
        #expect(hits.sound.sampleRate == 48_000)
        #expect(hits.sound.frameCount == 3_360)
        hits.start()
        hits.hit()
        output.run(0.1)
        #expect(output.left.contains { abs($0) > 0.1 })
    }

    @Test func defaultSoundIsTheGeneratedClick() {
        let plain = HitSoundPlayer(host: OfflineOutput().host)
        #expect(plain.sound.samples == HitSound.click(sampleRate: 48_000).samples)
    }

    @Test func missingThemeSoundLeavesTheCurrentOne() {
        let before = hits.sound
        #expect(throws: SongUnavailableException.self) { try hits.loadSound(.filePath("/no/hit.wav")) }
        #expect(hits.sound === before)
    }
}
